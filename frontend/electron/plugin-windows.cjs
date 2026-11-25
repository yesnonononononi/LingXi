/**
 * 插件通用多窗口宿主（Electron 主进程）。
 *
 * <p>为声明了 `window` 权限与 `contributes.windows` 的插件提供受控的置顶悬浮窗口池：
 * <ul>
 *   <li>多窗口池与配额：单插件最多 4 个窗口、全局最多 8 个窗口，超限直接报错拒绝；</li>
 *   <li>位置持久化与多显示器钳制：独立保存至 `&lt;userData&gt;/plugin-window-state/&lt;pluginId&gt;.&lt;winId&gt;.json`；</li>
 *   <li>共享光标采样器：多个窗口共享同一条 16ms 采样定时器，全部隐藏即停表；</li>
 *   <li>安全边界：规格白名单化（最大 1200×1200、禁止 fullscreen / 自定义 webPreferences），
 *       所有窗口内 IPC 严格校验 `event.sender.id === win.webContents.id`。</li>
 * </ul></p>
 *
 * @module electron/plugin-windows
 */
'use strict';

const path = require('node:path');
const {
  DEFAULT_WIDTH,
  DEFAULT_HEIGHT,
  clampIntoWorkArea,
  normalizeDimension,
  readWindowState,
  resolveInitialBounds,
  resolveStateFilePath,
  writeWindowState,
} = require('./plugin-window-bounds.cjs');
const { SharedCursorSampler } = require('./plugin-cursor-sampler.cjs');
const { PluginTrayRegistry } = require('./plugin-tray.cjs');

const MAX_WINDOWS_PER_PLUGIN = 4;
const MAX_WINDOWS_GLOBAL = 8;
const ALWAYS_ON_TOP_LEVEL = 'screen-saver';

function detectReducedMotion(electronApi) {
  try {
    const app = electronApi && electronApi.app;
    if (app && typeof app.prefersReducedMotion === 'function' && app.prefersReducedMotion()) {
      return true;
    }
    const sys = electronApi && electronApi.systemPreferences;
    if (sys && typeof sys.getAnimationEnabled === 'function' && sys.getAnimationEnabled() === false) {
      return true;
    }
  } catch {
    // 系统偏好查询失败时不阻塞窗口运行，按 false 处理
  }
  return false;
}

function windowKeyOf(pluginId, winId) {
  return `${pluginId}:${winId}`;
}

function easingProgress(t, easing) {
  if (easing === 'linear') return t;
  if (easing === 'ease-in') return t * t;
  if (easing === 'ease-out') return 1 - (1 - t) * (1 - t);
  // 默认 ease-in-out
  return t < 0.5 ? 2 * t * t : 1 - Math.pow(-2 * t + 2, 2) / 2;
}

function sanitizeMenuItems(items, onCommand) {
  if (!Array.isArray(items)) return [];
  const out = [];
  for (const item of items) {
    if (!item || typeof item !== 'object') continue;
    if (item.type === 'separator') {
      out.push({ type: 'separator' });
      continue;
    }
    const id = typeof item.id === 'string' ? item.id.trim() : '';
    const label = typeof item.label === 'string' ? item.label : '';
    if (!id || !label) continue;
    const type = item.type === 'checkbox' ? 'checkbox' : 'normal';
    const entry = {
      id,
      label,
      type,
      enabled: item.enabled !== false,
      click: () => onCommand(id, item.payload),
    };
    if (type === 'checkbox') {
      entry.checked = item.checked === true;
    }
    out.push(entry);
  }
  return out;
}

/**
 * 创建并注册插件窗口宿主。
 *
 * @param {object} deps
 * @param {object} deps.ipcMain
 * @param {typeof import('electron').BrowserWindow} deps.BrowserWindow
 * @param {object} deps.screen
 * @param {object} deps.Menu
 * @param {object} deps.app
 * @param {object} [deps.systemPreferences]
 * @param {string} deps.userDataDir
 * @param {string} deps.frontendRoot
 * @param {boolean} deps.isDev
 * @param {string} [deps.devServerUrl]
 * @param {(event: object, channel: string) => boolean} deps.assertTrustedSender
 * @param {() => void} [deps.onTrayChange]
 */
function registerPluginWindows(deps) {
  const {
    ipcMain,
    BrowserWindow,
    screen,
    Menu,
    app,
    systemPreferences,
    userDataDir,
    frontendRoot,
    isDev,
    devServerUrl = 'http://localhost:5174',
    assertTrustedSender,
    onTrayChange,
  } = deps;

  const trayRegistry = new PluginTrayRegistry();
  /** @type {Map<string, {pluginId: string, windows: Map<string, object>, tray: Array<object>, builtin: boolean}>} */
  const registeredPlugins = new Map();
  /** @type {Map<string, object>} key = `${pluginId}:${winId}` */
  const pool = new Map();
  /** @type {Map<number, object>} key = webContents.id */
  const byWebContentsId = new Map();

  const cursorSampler = new SharedCursorSampler({
    getCursorPoint: () => screen.getCursorScreenPoint(),
  });

  function resolveEntryUrl(pluginId, winId, entryRel) {
    const query = `plugin=${encodeURIComponent(pluginId)}&window=${encodeURIComponent(winId)}&entry=${encodeURIComponent(entryRel)}`;
    if (isDev) {
      const base = String(devServerUrl).replace(/\/+$/, '');
      return `${base}/plugin-window.html?${query}`;
    }
    const htmlPath = path.join(frontendRoot, 'dist', 'plugin-window.html');
    return `file://${htmlPath.replace(/\\/g, '/')}?${query}`;
  }

  function safeSend(entry, channel, payload) {
    if (!entry || !entry.win || entry.win.isDestroyed()) return false;
    const wc = entry.win.webContents;
    if (!wc || wc.isDestroyed()) return false;
    try {
      wc.send(channel, payload);
      return true;
    } catch {
      return false;
    }
  }

  function persistWindowBounds(entry) {
    if (!entry || !entry.win || entry.win.isDestroyed()) return;
    const bounds = entry.win.getBounds();
    writeWindowState(entry.statePath, {
      x: bounds.x,
      y: bounds.y,
      width: bounds.width,
      height: bounds.height,
      updatedAt: new Date().toISOString(),
    });
  }

  function stopAnimation(entry) {
    if (!entry || !entry.animTimer) return;
    clearInterval(entry.animTimer);
    entry.animTimer = null;
    if (entry.animResolve) {
      const resolve = entry.animResolve;
      entry.animResolve = null;
      resolve();
    }
  }

  function setEntryVisibility(entry, visible) {
    if (!entry || !entry.win || entry.win.isDestroyed()) return false;
    const target = Boolean(visible);
    if (target) {
      if (!entry.win.isVisible()) {
        entry.win.showInactive();
      }
    } else if (entry.win.isVisible()) {
      entry.win.hide();
    }
    entry.visible = target;
    cursorSampler.setWindowVisible(entry.key, target);
    safeSend(entry, 'plugin-window:visibility', target);
    onTrayChange?.();
    return target;
  }

  function applyClickThrough(entry, ignore, forward) {
    if (!entry || !entry.win || entry.win.isDestroyed()) return;
    const nextIgnore = Boolean(ignore);
    const nextForward = nextIgnore && Boolean(forward);
    if (entry.ignoring === nextIgnore && entry.forward === nextForward) return;
    entry.ignoring = nextIgnore;
    entry.forward = nextForward;
    entry.win.setIgnoreMouseEvents(nextIgnore, nextForward ? { forward: true } : undefined);
  }

  function countPluginWindows(pluginId) {
    let count = 0;
    for (const entry of pool.values()) {
      if (entry.pluginId === pluginId) count += 1;
    }
    return count;
  }

  function toPublicHandle(entry) {
    return {
      pluginId: entry.pluginId,
      id: entry.winId,
      visible: entry.visible,
    };
  }

  function openWindow(pluginId, winId) {
    const reg = registeredPlugins.get(pluginId);
    if (!reg) {
      throw new Error(`插件 ${pluginId} 未注册或未声明窗口能力`);
    }
    const spec = reg.windows.get(winId);
    if (!spec) {
      throw new Error(`插件 ${pluginId} 未在 manifest.contributes.windows 中声明窗口 ${winId}`);
    }
    const key = windowKeyOf(pluginId, winId);
    const existing = pool.get(key);
    if (existing && !existing.win.isDestroyed()) {
      return toPublicHandle(existing);
    }

    if (countPluginWindows(pluginId) >= MAX_WINDOWS_PER_PLUGIN) {
      throw new Error(`插件 ${pluginId} 打开窗口数已达上限（最多 ${MAX_WINDOWS_PER_PLUGIN} 个）`);
    }
    if (pool.size >= MAX_WINDOWS_GLOBAL) {
      throw new Error(`全局插件窗口数已达上限（最多 ${MAX_WINDOWS_GLOBAL} 个）`);
    }

    const winOpts = spec.window && typeof spec.window === 'object' ? spec.window : {};
    const width = normalizeDimension(winOpts.width, DEFAULT_WIDTH);
    const height = normalizeDimension(winOpts.height, DEFAULT_HEIGHT);
    const placement = typeof winOpts.placement === 'string' ? winOpts.placement : 'bottom-right';
    const statePath = resolveStateFilePath(userDataDir, pluginId, winId);
    const saved = readWindowState(statePath);
    const displays = screen.getAllDisplays();
    const primaryArea = screen.getPrimaryDisplay().workArea;
    const initial = resolveInitialBounds({ saved, size: { width, height }, placement, displays, primaryArea });

    const alwaysOnTop = winOpts.alwaysOnTop !== false;
    const clickThroughMode = typeof winOpts.clickThrough === 'string' ? winOpts.clickThrough : 'never';

    const win = new BrowserWindow({
      x: initial.x,
      y: initial.y,
      width: initial.width,
      height: initial.height,
      title: typeof spec.title === 'string' ? spec.title : winId,
      show: false,
      frame: winOpts.frame === true,
      transparent: winOpts.transparent !== false,
      backgroundColor: winOpts.transparent !== false ? '#00000000' : undefined,
      hasShadow: winOpts.hasShadow === true,
      resizable: winOpts.resizable === true,
      movable: winOpts.movable === true,
      minimizable: false,
      maximizable: false,
      fullscreenable: false,
      skipTaskbar: winOpts.skipTaskbar !== false,
      alwaysOnTop,
      focusable: winOpts.focusable === true,
      acceptFirstMouse: true,
      webPreferences: {
        preload: path.join(__dirname, 'plugin-window-preload.cjs'),
        nodeIntegration: false,
        contextIsolation: true,
        sandbox: false,
        backgroundThrottling: false,
        additionalArguments: [
          `--lx-plugin-id=${pluginId}`,
          `--lx-window-id=${winId}`,
        ],
      },
    });

    if (alwaysOnTop) {
      win.setAlwaysOnTop(true, ALWAYS_ON_TOP_LEVEL);
    }

    const entry = {
      key,
      pluginId,
      winId,
      spec,
      win,
      webContentsId: win.webContents.id,
      statePath,
      visible: false,
      ignoring: false,
      forward: false,
      dragging: false,
      cursorUnsub: null,
      animTimer: null,
      animResolve: null,
    };

    if (clickThroughMode === 'manual') {
      applyClickThrough(entry, true, true);
    } else if (clickThroughMode === 'always') {
      applyClickThrough(entry, true, false);
    }

    win.webContents.setWindowOpenHandler(() => ({ action: 'deny' }));
    win.webContents.on('will-navigate', (event) => {
      event.preventDefault();
    });

    pool.set(key, entry);
    byWebContentsId.set(entry.webContentsId, entry);

    const onDisplayChange = () => {
      if (!entry.win || entry.win.isDestroyed()) return;
      const cur = entry.win.getBounds();
      const clamped = clampIntoWorkArea(cur, screen.getAllDisplays(), screen.getPrimaryDisplay().workArea, placement);
      if (clamped.x !== cur.x || clamped.y !== cur.y) {
        entry.win.setBounds(clamped);
        persistWindowBounds(entry);
      }
    };
    screen.on('display-metrics-changed', onDisplayChange);
    screen.on('display-removed', onDisplayChange);

    win.once('closed', () => {
      screen.removeListener('display-metrics-changed', onDisplayChange);
      screen.removeListener('display-removed', onDisplayChange);
      stopAnimation(entry);
      if (entry.cursorUnsub) {
        entry.cursorUnsub();
        entry.cursorUnsub = null;
      }
      cursorSampler.removeWindow(entry.key);
      pool.delete(entry.key);
      byWebContentsId.delete(entry.webContentsId);
      onTrayChange?.();
    });

    win.loadURL(resolveEntryUrl(pluginId, winId, spec.entry));
    return toPublicHandle(entry);
  }

  function closeWindow(pluginId, winId) {
    const key = windowKeyOf(pluginId, winId);
    const entry = pool.get(key);
    if (!entry) return;
    persistWindowBounds(entry);
    stopAnimation(entry);
    if (entry.win && !entry.win.isDestroyed()) {
      entry.win.destroy();
    }
    pool.delete(key);
    byWebContentsId.delete(entry.webContentsId);
    cursorSampler.removeWindow(key);
    onTrayChange?.();
  }

  function closeAllForPlugin(pluginId) {
    const targets = [...pool.values()].filter(entry => entry.pluginId === pluginId);
    for (const entry of targets) {
      closeWindow(entry.pluginId, entry.winId);
    }
  }

  function isWindowVisible(pluginId, winId) {
    const entry = pool.get(windowKeyOf(pluginId, winId));
    return Boolean(entry && entry.visible && entry.win && !entry.win.isDestroyed());
  }

  function toggleWindow(pluginId, winId) {
    const key = windowKeyOf(pluginId, winId);
    let entry = pool.get(key);
    if (!entry || entry.win.isDestroyed()) {
      openWindow(pluginId, winId);
      entry = pool.get(key);
      if (!entry) return false;
      return setEntryVisibility(entry, true);
    }
    return setEntryVisibility(entry, !entry.visible);
  }

  function sendCommandToPlugin(pluginId, command, payload) {
    for (const entry of pool.values()) {
      if (entry.pluginId === pluginId) {
        safeSend(entry, 'plugin-window:command', { command, payload });
      }
    }
  }

  function registerPlugin(manifest) {
    if (!manifest || typeof manifest.id !== 'string') return;
    const windows = new Map();
    const rawWindows = Array.isArray(manifest.contributes?.windows) ? manifest.contributes.windows : [];
    for (const spec of rawWindows) {
      if (spec && typeof spec.id === 'string') {
        windows.set(spec.id, spec);
      }
    }
    const tray = Array.isArray(manifest.contributes?.tray) ? manifest.contributes.tray : [];
    registeredPlugins.set(manifest.id, {
      pluginId: manifest.id,
      windows,
      tray,
      builtin: manifest.builtin === true,
    });
    trayRegistry.setPluginItems(manifest.id, tray);
    onTrayChange?.();

    if (manifest.builtin !== true) {
      for (const spec of windows.values()) {
        if (spec.defaultVisible === true) {
          try {
            openWindow(manifest.id, spec.id);
            const entry = pool.get(windowKeyOf(manifest.id, spec.id));
            if (entry) setEntryVisibility(entry, true);
          } catch (err) {
            console.warn(`[plugin-windows] 默认打开窗口失败: plugin=${manifest.id}, win=${spec.id}, error=${(err && err.message) || err}`);
          }
        }
      }
    }
  }

  function unregisterPlugin(pluginId) {
    closeAllForPlugin(pluginId);
    registeredPlugins.delete(pluginId);
    trayRegistry.removePluginItems(pluginId);
    onTrayChange?.();
  }

  function resolveSenderEntry(event) {
    const senderId = event && event.sender ? event.sender.id : null;
    if (typeof senderId !== 'number') return null;
    const entry = byWebContentsId.get(senderId);
    if (!entry || !entry.win || entry.win.isDestroyed()) return null;
    return entry;
  }

  // ── 主窗口侧（ScopedWindowsApi）IPC ──
  const hostHandlers = {
    'plugin-windows:register-plugin': async (manifest) => {
      registerPlugin(manifest);
      return { ok: true };
    },
    'plugin-windows:unregister-plugin': async (pluginId) => {
      unregisterPlugin(pluginId);
      return { ok: true };
    },
    'plugin-windows:open': async ({ pluginId, winId }) => {
      return { ok: true, handle: openWindow(pluginId, winId) };
    },
    'plugin-windows:close': async ({ pluginId, winId }) => {
      closeWindow(pluginId, winId);
      return { ok: true };
    },
    'plugin-windows:close-all': async (pluginId) => {
      closeAllForPlugin(pluginId);
      return { ok: true };
    },
    'plugin-windows:show': async ({ pluginId, winId }) => {
      const entry = pool.get(windowKeyOf(pluginId, winId));
      if (!entry) throw new Error(`窗口未打开：${pluginId}/${winId}`);
      return { ok: true, visible: setEntryVisibility(entry, true) };
    },
    'plugin-windows:hide': async ({ pluginId, winId }) => {
      const entry = pool.get(windowKeyOf(pluginId, winId));
      if (!entry) return { ok: true };
      return { ok: true, visible: setEntryVisibility(entry, false) };
    },
    'plugin-windows:toggle': async ({ pluginId, winId }) => {
      return { ok: true, visible: toggleWindow(pluginId, winId) };
    },
    'plugin-windows:list': async (pluginId) => {
      const handles = [];
      for (const entry of pool.values()) {
        if (entry.pluginId === pluginId) handles.push(toPublicHandle(entry));
      }
      return { ok: true, handles };
    },
    'plugin-windows:send-command': async ({ pluginId, winId, command, payload }) => {
      const entry = pool.get(windowKeyOf(pluginId, winId));
      if (!entry) return { ok: false, error: `窗口未打开：${pluginId}/${winId}` };
      safeSend(entry, 'plugin-window:command', { command, payload });
      return { ok: true };
    },
  };

  for (const [channel, handler] of Object.entries(hostHandlers)) {
    ipcMain.handle(channel, async (event, payload) => {
      if (!assertTrustedSender?.(event, channel)) {
        return { ok: false, error: '来源未授权' };
      }
      try {
        return await handler(payload);
      } catch (err) {
        return { ok: false, error: err instanceof Error ? err.message : String(err) };
      }
    });
  }

  // ── 窗口页内（PluginWindowApi）IPC：严格校验 sender === 窗口 webContents.id ──
  const windowHandlers = {
    'plugin-window:show': async (entry) => setEntryVisibility(entry, true),
    'plugin-window:hide': async (entry) => setEntryVisibility(entry, false),
    'plugin-window:toggle': async (entry) => setEntryVisibility(entry, !entry.visible),
    'plugin-window:is-visible': async (entry) => entry.visible,
    'plugin-window:set-click-through': async (entry, payload) => {
      const ignore = Boolean(payload?.ignore);
      const forward = Boolean(payload?.options?.forward);
      applyClickThrough(entry, ignore, forward);
      return true;
    },
    'plugin-window:get-bounds': async (entry) => entry.win.getBounds(),
    'plugin-window:set-position': async (entry, payload) => {
      stopAnimation(entry);
      const cur = entry.win.getBounds();
      const x = Number(payload?.x);
      const y = Number(payload?.y);
      if (!Number.isFinite(x) || !Number.isFinite(y)) return cur;
      const placement = entry.spec.window?.placement || 'bottom-right';
      const next = clampIntoWorkArea(
        { x: Math.round(x), y: Math.round(y), width: cur.width, height: cur.height },
        screen.getAllDisplays(),
        screen.getPrimaryDisplay().workArea,
        placement,
      );
      entry.win.setBounds(next);
      return next;
    },
    'plugin-window:begin-drag': async (entry) => {
      stopAnimation(entry);
      entry.dragging = true;
      return true;
    },
    'plugin-window:end-drag': async (entry) => {
      entry.dragging = false;
      const cur = entry.win.getBounds();
      const placement = entry.spec.window?.placement || 'bottom-right';
      const clamped = clampIntoWorkArea(
        cur,
        screen.getAllDisplays(),
        screen.getPrimaryDisplay().workArea,
        placement,
      );
      if (clamped.x !== cur.x || clamped.y !== cur.y) {
        entry.win.setBounds(clamped);
      }
      persistWindowBounds(entry);
      return clamped;
    },
    'plugin-window:animate-to': async (entry, payload) => {
      stopAnimation(entry);
      const cur = entry.win.getBounds();
      const targetX = Number.isFinite(Number(payload?.target?.x)) ? Number(payload.target.x) : cur.x;
      const targetY = Number.isFinite(Number(payload?.target?.y)) ? Number(payload.target.y) : cur.y;
      const durationMs = Math.max(0, Math.min(10000, Number(payload?.options?.durationMs) || 0));
      const easing = typeof payload?.options?.easing === 'string' ? payload.options.easing : 'ease-in-out';
      const placement = entry.spec.window?.placement || 'bottom-right';

      if (durationMs === 0) {
        const next = clampIntoWorkArea(
          { x: Math.round(targetX), y: Math.round(targetY), width: cur.width, height: cur.height },
          screen.getAllDisplays(),
          screen.getPrimaryDisplay().workArea,
          placement,
        );
        entry.win.setBounds(next);
        return next;
      }

      const startX = cur.x;
      const startY = cur.y;
      const startTime = Date.now();

      return new Promise((resolve) => {
        entry.animResolve = resolve;
        entry.animTimer = setInterval(() => {
          if (!entry.win || entry.win.isDestroyed()) {
            stopAnimation(entry);
            return;
          }
          const elapsed = Date.now() - startTime;
          const rawT = Math.min(1, elapsed / durationMs);
          const p = easingProgress(rawT, easing);
          const next = clampIntoWorkArea(
            {
              x: Math.round(startX + (targetX - startX) * p),
              y: Math.round(startY + (targetY - startY) * p),
              width: cur.width,
              height: cur.height,
            },
            screen.getAllDisplays(),
            screen.getPrimaryDisplay().workArea,
            placement,
          );
          entry.win.setBounds(next);
          if (rawT >= 1) {
            stopAnimation(entry);
          }
        }, 16);
      });
    },
    'plugin-window:cursor-subscribe': async (entry, payload) => {
      if (entry.cursorUnsub) {
        entry.cursorUnsub();
        entry.cursorUnsub = null;
      }
      const intervalMs = payload?.intervalMs;
      entry.cursorUnsub = cursorSampler.subscribe(
        entry.key,
        (point) => safeSend(entry, 'plugin-window:cursor', point),
        { intervalMs, visible: entry.visible },
      );
      return true;
    },
    'plugin-window:cursor-unsubscribe': async (entry) => {
      if (entry.cursorUnsub) {
        entry.cursorUnsub();
        entry.cursorUnsub = null;
      }
      return true;
    },
    'plugin-window:prefers-reduced-motion': async () => {
      return detectReducedMotion({ app, systemPreferences });
    },
  };

  for (const [channel, handler] of Object.entries(windowHandlers)) {
    ipcMain.handle(channel, async (event, payload) => {
      const entry = resolveSenderEntry(event);
      if (!entry) {
        throw new Error(`未授权的插件窗口调用：${channel}`);
      }
      return handler(entry, payload);
    });
  }

  const onContextMenu = (event, items) => {
    const entry = resolveSenderEntry(event);
    if (!entry || !Menu) return;
    const template = sanitizeMenuItems(items, (commandId, payload) => {
      safeSend(entry, 'plugin-window:command', { command: commandId, payload });
    });
    if (template.length === 0) return;
    const menu = Menu.buildFromTemplate(template);
    menu.popup({ window: entry.win });
  };
  ipcMain.on('plugin-window:context-menu', onContextMenu);

  return {
    MAX_WINDOWS_PER_PLUGIN,
    MAX_WINDOWS_GLOBAL,
    trayRegistry,
    cursorSampler,
    registerPlugin,
    unregisterPlugin,
    openWindow,
    closeWindow,
    closeAllForPlugin,
    isWindowVisible,
    toggleWindow,
    sendCommandToPlugin,
    prefersReducedMotion: () => detectReducedMotion({ app, systemPreferences }),
    close() {
      for (const pluginId of [...registeredPlugins.keys()]) {
        unregisterPlugin(pluginId);
      }
      cursorSampler.dispose();
      for (const channel of Object.keys(hostHandlers)) ipcMain.removeHandler(channel);
      for (const channel of Object.keys(windowHandlers)) ipcMain.removeHandler(channel);
      ipcMain.removeListener('plugin-window:context-menu', onContextMenu);
    },
  };
}

module.exports = {
  MAX_WINDOWS_PER_PLUGIN,
  MAX_WINDOWS_GLOBAL,
  ALWAYS_ON_TOP_LEVEL,
  detectReducedMotion,
  registerPluginWindows,
};
