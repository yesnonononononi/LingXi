/**
 * 自动化门面：把标签、脚本、输入、截图能力交给 electron/mcp/tools 下的工具实现。
 *
 * <p>工具层只认这个门面，不直接碰 Electron：面板可见时用原生 sendInputEvent，
 * 收起时（视图在幕后宿主窗口里）改用 CDP 派发——原生键盘事件在不可见视图上会被吞掉。</p>
 */

const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const {randomUUID} = require('node:crypto');
const {runPageScript, runEvaluateScript} = require('../mcp/page-scripts.cjs');
const {toCdpKeyEvents} = require('../mcp/keymap.cjs');
const {listTools} = require('../mcp/registry.cjs');
const {
  CHANNELS,
  DEFAULT_CLICK_SELECTOR,
  DEFAULT_INTERACTIVE_SELECTOR,
  DEFAULT_SCREENSHOT_VIEWPORT,
  HIDDEN_VIEW_SIZE,
  readImageDimensions,
} = require('./contract.cjs');
const {snapshot, publish} = require('./preview-context.cjs');
const {applyLayout} = require('./view-layout.cjs');
const {beginAgentControl, endAgentControl} = require('./agent-overlay.cjs');
const {attachCdpNetworkTap, detachCdpNetworkTap} = require('./network-tap.cjs');
const {getState, requireTab, createTab, destroyTab, resolveOpenTarget, load} = require('./page-tab.cjs');

/** 在 debugger 会话里跑一段 CDP 命令，按需 attach / detach。 */
async function withDebugger(contents, fn) {
  const dbg = contents?.debugger;
  if (!dbg || typeof dbg.sendCommand !== 'function') {
    throw new Error('当前网页实例不支持 CDP debugger');
  }
  const attachedByUs = typeof dbg.isAttached === 'function' ? !dbg.isAttached() : false;
  if (attachedByUs) dbg.attach('1.3');
  try {
    return await fn(dbg);
  } finally {
    if (attachedByUs && typeof dbg.isAttached === 'function' && dbg.isAttached()) {
      dbg.detach();
    }
  }
}

/**
 * 取自动化用的标签状态，必要时在幕后把标签建起来。
 *
 * <p>用户收起预览面板后 agent 仍要用浏览器，所以这里**不主动把面板弹出来**：
 * 只有浏览器在本代还没露过面（generation 仍为 0）时才请渲染层展开一次，
 * 且每个状态只请一次——渲染层没响应时不再反复打扰。可见性由渲染层按自己的布局决定。</p>
 */
async function ensureAutomationState(ctx) {
  const window = ctx.deps.getWindow();
  if (!window || window.isDestroyed()) {
    throw new Error('主窗口未就绪或已关闭');
  }
  const state = getState(ctx, window);
  if (state.generation <= 0 && !state.ensureOpenSent) {
    state.ensureOpenSent = true;
    if (!state.host.isDestroyed()) state.host.send(CHANNELS.ensureOpen, {});
    // 首次露面的展开是锦上添花：只等一小段让面板铺开，铺不开就按幕后视口继续
    const deadline = Date.now() + 800;
    while ((state.closed || state.generation <= 0) && Date.now() < deadline) {
      await new Promise(resolve => setTimeout(resolve, 40));
    }
  }
  if (state.closed) {
    state.closed = false;
    if (state.generation <= 0) state.generation = 1;
  }
  if (!state.tabs.size) createTab(ctx, state);
  applyLayout(ctx, state);
  return state;
}

function normalizeSessionId(value) {
  if (typeof value === 'string') return value.trim();
  if (typeof value === 'number' && Number.isFinite(value)) return String(value);
  return '';
}

/** 会话隔离：标签一旦绑定会话，其它会话不许操作。 */
function assertTabSession(tab, sessionId) {
  if (!tab) return;
  if (tab.ownerSessionId && !sessionId) {
    throw new Error(`会话隔离拒绝：标签页 ${tab.id} 已绑定会话 ${tab.ownerSessionId}，调用必须携带一致的 sessionId`);
  }
  if (tab.ownerSessionId && sessionId && tab.ownerSessionId !== sessionId) {
    throw new Error(`会话隔离拒绝：标签页 ${tab.id} 属于会话 ${tab.ownerSessionId}，当前会话 ${sessionId} 无权操作`);
  }
}

/** 定位本次调用要操作的标签：优先指定 id，其次本会话已有标签，最后才新建。 */
function resolveAutomationTab(ctx, state, tabId, sessionId = '') {
  if (typeof tabId === 'string' && tabId.trim()) {
    const target = requireTab(state, tabId.trim());
    assertTabSession(target, sessionId);
    if (sessionId && !target.ownerSessionId && !target.url) {
      target.ownerSessionId = sessionId;
      target.openedByAgent = true;
    }
    return target;
  }
  if (sessionId) {
    const active = state.tabs.get(state.activeTabId);
    if (active && active.ownerSessionId === sessionId) return active;
    for (const candidate of state.tabs.values()) {
      if (candidate.ownerSessionId === sessionId) return candidate;
    }
    if (active && !active.ownerSessionId && !active.url) {
      active.ownerSessionId = sessionId;
      active.openedByAgent = true;
      return active;
    }
    return createTab(ctx, state, {ownerSessionId: sessionId, openedByAgent: true});
  }
  const active = state.tabs.get(state.activeTabId);
  if (active) {
    assertTabSession(active, '');
    return active;
  }
  const first = state.tabs.values().next().value;
  if (first) {
    assertTabSession(first, '');
    state.activeTabId = first.id;
    return first;
  }
  return createTab(ctx, state);
}

function waitForTabLoad(tab, waitMs, timeoutMs) {
  return new Promise(resolve => {
    const contents = tab.contents;
    if (!contents || contents.isDestroyed()) {
      resolve({loadState: 'failed', errorDescription: '网页实例已销毁'});
      return;
    }
    const effectiveWaitMs = Number.isFinite(waitMs) && waitMs > 0 ? Math.min(waitMs, 30000) : timeoutMs;
    let settled = false;
    let timer;
    const cleanup = () => {
      if (timer) clearTimeout(timer);
      contents.removeListener('did-finish-load', onFinish);
      contents.removeListener('did-fail-load', onFail);
      contents.removeListener('did-stop-loading', onStop);
    };
    const finish = result => {
      if (settled) return;
      settled = true;
      cleanup();
      resolve(result);
    };
    const onFinish = () => {
      if (tab.committedNavigation) finish({loadState: tab.loadState || 'loaded'});
    };
    const onFail = (_event, code, description, _url, mainFrame) => {
      if (mainFrame && code !== -3) finish({loadState: 'failed', errorCode: code, errorDescription: description});
    };
    const onStop = () => {
      if (!contents.isLoadingMainFrame()) finish({loadState: tab.loadState || 'stopped'});
    };
    contents.on('did-finish-load', onFinish);
    contents.on('did-fail-load', onFail);
    contents.on('did-stop-loading', onStop);
    timer = setTimeout(() => finish({loadState: 'timeout'}), effectiveWaitMs);
  });
}

function waitUntilAgentResumed(tab) {
  if (!tab.agentPaused) return Promise.resolve();
  return new Promise((resolve, reject) => {
    if (!Array.isArray(tab.agentResumeWaiters)) tab.agentResumeWaiters = [];
    tab.agentResumeWaiters.push({resolve, reject});
  });
}

async function withAgentControl(tab, fn) {
  const depth = Number(tab._agentControlDepth) || 0;
  if (depth === 0) {
    await waitUntilAgentResumed(tab);
    beginAgentControl(tab);
    tab.agentDispatching = true;
  }
  tab._agentControlDepth = depth + 1;
  try {
    return await fn();
  } finally {
    tab._agentControlDepth = Math.max(0, (Number(tab._agentControlDepth) || 1) - 1);
    if (tab._agentControlDepth === 0) {
      tab.agentDispatching = false;
      endAgentControl(tab);
    }
  }
}

/** 观察一次动作是否引发导航（含 SPA 页内导航与新开子标签）：动作前注册监听，动作后 settle。 */
function beginNavigationWatch(tab) {
  const contents = tab.contents;
  if (!contents || contents.isDestroyed() || typeof contents.on !== 'function') {
    return {settle: async () => null};
  }
  let sawFullNav = false;
  let sawInPlaceNav = false;
  let openedTab = null;
  let settleHandler = null;

  const onStart = (_event, _url, inPlace, mainFrame) => {
    if (!mainFrame) return;
    if (inPlace) {
      sawInPlaceNav = true;
    } else {
      sawFullNav = true;
    }
    settleHandler?.();
  };
  const onInPage = (_event, _url, mainFrame) => {
    if (!mainFrame) return;
    sawInPlaceNav = true;
    settleHandler?.();
  };
  const prevChildHook = tab.onChildTabOpened;
  const onChildOpened = childTab => {
    openedTab = childTab;
    settleHandler?.();
  };
  tab.onChildTabOpened = onChildOpened;
  contents.on('did-start-navigation', onStart);
  contents.on('did-navigate-in-page', onInPage);

  return {
    settle: ({silenceMs = 150, maxWaitMs = 5000} = {}) => new Promise(resolve => {
      let settled = false;
      let silenceTimer = null;
      let inPlaceTimer = null;
      let hardTimer = null;
      let childCleanup = null;

      const finish = () => {
        if (settled) return;
        settled = true;
        clearTimeout(silenceTimer);
        clearTimeout(inPlaceTimer);
        clearTimeout(hardTimer);
        contents.removeListener('did-start-navigation', onStart);
        contents.removeListener('did-navigate-in-page', onInPage);
        contents.removeListener('did-stop-loading', onStop);
        if (childCleanup) childCleanup();
        if (tab.onChildTabOpened === onChildOpened) {
          tab.onChildTabOpened = prevChildHook;
        }
        const result = {
          url: tab.url,
          title: tab.title,
          loadState: tab.loadState,
          navigated: sawFullNav || sawInPlaceNav || Boolean(openedTab),
        };
        if (sawInPlaceNav && !sawFullNav && !openedTab) {
          result.inPlace = true;
        }
        if (openedTab) {
          result.openedTabId = openedTab.id;
          result.openedUrl = openedTab.url;
          result.openedTitle = openedTab.title;
        }
        resolve(result);
      };

      const onStop = () => {
        if (sawFullNav) finish();
      };

      const watchOpenedChild = () => {
        if (!openedTab || childCleanup) return;
        clearTimeout(silenceTimer);
        clearTimeout(inPlaceTimer);
        const childContents = openedTab.contents;
        if (!openedTab.isLoading || !childContents || typeof childContents.on !== 'function') {
          finish();
          return;
        }
        const onChildDone = () => finish();
        const onChildFail = (_event, code, _desc, _url, mainFrame) => {
          if (mainFrame && code !== -3) finish();
        };
        childContents.on('did-finish-load', onChildDone);
        childContents.on('did-stop-loading', onChildDone);
        childContents.on('did-fail-load', onChildFail);
        childCleanup = () => {
          if (typeof childContents.removeListener === 'function') {
            childContents.removeListener('did-finish-load', onChildDone);
            childContents.removeListener('did-stop-loading', onChildDone);
            childContents.removeListener('did-fail-load', onChildFail);
          }
        };
      };

      settleHandler = () => {
        if (openedTab) {
          watchOpenedChild();
          return;
        }
        if (sawFullNav) {
          clearTimeout(inPlaceTimer);
          return;
        }
        if (sawInPlaceNav && !inPlaceTimer) {
          clearTimeout(silenceTimer);
          inPlaceTimer = setTimeout(() => {
            if (!sawFullNav && !openedTab) finish();
          }, 40);
        }
      };

      contents.on('did-stop-loading', onStop);
      if (openedTab) {
        watchOpenedChild();
      } else if (sawInPlaceNav && !sawFullNav) {
        inPlaceTimer = setTimeout(() => {
          if (!sawFullNav && !openedTab) finish();
        }, 40);
      } else if (!sawFullNav) {
        // 动作后这段时间内没有任何主框架导航或新开标签起头，就判定为「不导航」
        silenceTimer = setTimeout(() => {
          if (!sawFullNav && !sawInPlaceNav && !openedTab) finish();
        }, silenceMs);
      }
      hardTimer = setTimeout(finish, maxWaitMs);
    }),
  };
}

/**
 * 截图：优先 CDP（可控视口、整页与有损压缩），失败回退原生 capturePage。
 *
 * @param tab 目标标签
 * @param options 视口、缩放与编码要求
 * @param nativeImage Electron nativeImage，用于缩放与量尺寸
 */
async function captureScreenshot(
  tab,
  {maxWidth, viewportWidth, viewportHeight, fullPage, format = 'jpeg', quality = 80} = {},
  nativeImage,
) {
  const contents = tab.contents;
  if (!contents || contents.isDestroyed()) throw new Error('网页实例不可用');
  const requestedFormat = format === 'png' || format === 'webp' ? format : 'jpeg';
  const effectiveQuality = Number.isFinite(quality) ? Math.max(1, Math.min(100, Math.round(quality))) : 80;
  // 幕后（面板收起）时视图在屏幕外的宿主窗口里，没有合成帧可等，rAF 不会来。
  const offstage = Boolean(tab.offstage);
  const settleFrame = async () => {
    if (offstage) {
      await new Promise(resolve => setTimeout(resolve, 80));
      return;
    }
    await runPageScript(contents, 'raf-wait').catch(() => undefined);
  };
  const captureWidth = viewportWidth > 0 ? viewportWidth : HIDDEN_VIEW_SIZE.width;
  const captureHeight = viewportWidth > 0 ? viewportHeight : HIDDEN_VIEW_SIZE.height;
  const actualViewport = offstage
    ? HIDDEN_VIEW_SIZE
    : (typeof tab?.view?.getBounds === 'function' ? tab.view.getBounds() : null);
  const sameViewport = Boolean(
    actualViewport
    && actualViewport.width === captureWidth
    && actualViewport.height === captureHeight,
  );
  const needsOverride = viewportWidth > 0 && !sameViewport;
  let imageBuffer = null;
  let finalSize = null;
  let actualFormat = requestedFormat;
  let mimeType = requestedFormat === 'jpeg'
    ? 'image/jpeg'
    : (requestedFormat === 'webp' ? 'image/webp' : 'image/png');
  const canUseCdp = (needsOverride || fullPage || offstage || requestedFormat === 'webp')
    && Boolean(contents.debugger && typeof contents.debugger.sendCommand === 'function');
  if (canUseCdp) {
    try {
      const cdpResult = await withDebugger(contents, async dbg => {
        let metricsOverridden = false;
        try {
          if (needsOverride) {
            await dbg.sendCommand('Emulation.setDeviceMetricsOverride', {
              width: captureWidth,
              height: captureHeight,
              deviceScaleFactor: 1,
              mobile: false,
            });
            metricsOverridden = true;
            await settleFrame();
          }
          const captureParams = {format: requestedFormat};
          if (requestedFormat !== 'png') captureParams.quality = effectiveQuality;
          if (fullPage) captureParams.captureBeyondViewport = true;
          return await dbg.sendCommand('Page.captureScreenshot', captureParams);
        } finally {
          if (metricsOverridden) {
            await dbg.sendCommand('Emulation.clearDeviceMetricsOverride').catch(() => undefined);
          }
        }
      });
      if (cdpResult && typeof cdpResult.data === 'string' && cdpResult.data) {
        imageBuffer = Buffer.from(cdpResult.data, 'base64');
        if (nativeImage && typeof nativeImage.createFromBuffer === 'function') {
          let image = nativeImage.createFromBuffer(imageBuffer);
          let size = image.getSize();
          if (Number.isFinite(maxWidth) && maxWidth > 0 && size.width > maxWidth) {
            image = image.resize({width: Math.round(maxWidth)});
            size = image.getSize();
            if (actualFormat === 'jpeg' && typeof image.toJPEG === 'function') {
              imageBuffer = image.toJPEG(effectiveQuality);
            } else {
              imageBuffer = image.toPNG();
              actualFormat = 'png';
              mimeType = 'image/png';
            }
          }
          if (size.width > 0 && size.height > 0) finalSize = size;
        }
        if (!finalSize) {
          finalSize = readImageDimensions(imageBuffer) || {
            width: captureWidth || DEFAULT_SCREENSHOT_VIEWPORT.width,
            height: captureHeight,
          };
        }
      }
    } catch {
      // CDP 截图失败（如被外部 DevTools 占用）时回退到原生 capturePage
      imageBuffer = null;
      finalSize = null;
    }
  }
  if (!imageBuffer) {
    let image = await contents.capturePage();
    const size = image.getSize();
    if (Number.isFinite(maxWidth) && maxWidth > 0 && size.width > maxWidth) {
      image = image.resize({width: Math.round(maxWidth)});
    }
    finalSize = image.getSize();
    if (requestedFormat !== 'png' && typeof image.toJPEG === 'function') {
      imageBuffer = image.toJPEG(effectiveQuality);
      actualFormat = 'jpeg';
      mimeType = 'image/jpeg';
    } else {
      imageBuffer = image.toPNG();
      actualFormat = 'png';
      mimeType = 'image/png';
    }
  }
  return {buffer: imageBuffer, width: finalSize.width, height: finalSize.height, format: actualFormat, mimeType};
}

async function saveScreenshot(buffer, savePath, format = 'png') {
  if (savePath) {
    if (!path.isAbsolute(savePath)) throw new Error('savePath 必须是绝对路径');
    const target = path.normalize(savePath);
    await fs.promises.mkdir(path.dirname(target), {recursive: true});
    await fs.promises.writeFile(target, buffer);
    return target;
  }
  const ext = format === 'jpeg' ? 'jpg' : (format === 'webp' ? 'webp' : 'png');
  const dir = process.platform === 'win32' && process.env.PUBLIC
    ? path.join(process.env.PUBLIC, 'lingxi-browser-mcp')
    : path.join(os.tmpdir(), 'lingxi-browser-mcp');
  await fs.promises.mkdir(dir, {recursive: true});
  const filePath = path.join(dir, `shot-${Date.now()}-${randomUUID().slice(0, 8)}.${ext}`);
  await fs.promises.writeFile(filePath, buffer);
  return filePath;
}

/** 视图对用户确实可见：未搬进幕后宿主、且所属宿主窗口未隐藏到托盘（否则 Chromium 会吞掉原生输入）。 */
function isHostViewVisible(tab) {
  if (!tab?.view?.getVisible?.() || tab?.offstage) return false;
  if (typeof tab?.parent?.isVisible === 'function' && !tab.parent.isVisible()) return false;
  return true;
}

/** 派发坐标鼠标事件：面板可见走原生，幕后或托盘隐藏走 CDP。 */
async function dispatchMouse(tab, {x, y, button = 'left', clickCount = 1, hoverOnly = false, dragTo = null} = {}) {
  const targetX = Math.round(x);
  const targetY = Math.round(y);
  const count = Math.max(1, Math.min(3, Math.round(clickCount || 1)));
  if (isHostViewVisible(tab) && typeof tab?.contents?.sendInputEvent === 'function') {
    if (!hoverOnly) tab.contents.focus?.();
    tab.contents.sendInputEvent({type: 'mouseMove', x: targetX, y: targetY});
    if (!hoverOnly) {
      if (dragTo && Number.isFinite(dragTo.x) && Number.isFinite(dragTo.y)) {
        const endX = Math.round(dragTo.x);
        const endY = Math.round(dragTo.y);
        tab.contents.sendInputEvent({type: 'mouseDown', x: targetX, y: targetY, button, clickCount: 1});
        tab.contents.sendInputEvent({type: 'mouseMove', x: endX, y: endY});
        tab.contents.sendInputEvent({type: 'mouseUp', x: endX, y: endY, button, clickCount: 1});
      } else {
        for (let i = 1; i <= count; i += 1) {
          tab.contents.sendInputEvent({type: 'mouseDown', x: targetX, y: targetY, button, clickCount: i});
          tab.contents.sendInputEvent({type: 'mouseUp', x: targetX, y: targetY, button, clickCount: i});
        }
      }
    }
    return {ok: true, channel: 'native', x: targetX, y: targetY, button, clickCount: count, hoverOnly, dragged: Boolean(dragTo)};
  }
  if (tab?.contents?.debugger && typeof tab.contents.debugger.sendCommand === 'function') {
    await withDebugger(tab.contents, async dbg => {
      await dbg.sendCommand('Input.dispatchMouseEvent', {type: 'mouseMoved', x: targetX, y: targetY, button: 'none'});
      if (hoverOnly) return;
      if (dragTo && Number.isFinite(dragTo.x) && Number.isFinite(dragTo.y)) {
        const endX = Math.round(dragTo.x);
        const endY = Math.round(dragTo.y);
        await dbg.sendCommand('Input.dispatchMouseEvent', {type: 'mousePressed', x: targetX, y: targetY, button, clickCount: 1});
        await dbg.sendCommand('Input.dispatchMouseEvent', {type: 'mouseMoved', x: endX, y: endY, button});
        await dbg.sendCommand('Input.dispatchMouseEvent', {type: 'mouseReleased', x: endX, y: endY, button, clickCount: 1});
        return;
      }
      for (let i = 1; i <= count; i += 1) {
        await dbg.sendCommand('Input.dispatchMouseEvent', {type: 'mousePressed', x: targetX, y: targetY, button, clickCount: i});
        await dbg.sendCommand('Input.dispatchMouseEvent', {type: 'mouseReleased', x: targetX, y: targetY, button, clickCount: i});
      }
    });
    return {ok: true, channel: 'cdp', x: targetX, y: targetY, button, clickCount: count, hoverOnly, dragged: Boolean(dragTo)};
  }
  if (typeof tab?.contents?.sendInputEvent === 'function') {
    tab.contents.focus?.();
    tab.contents.sendInputEvent({type: 'mouseMove', x: targetX, y: targetY});
    if (!hoverOnly) {
      for (let i = 1; i <= count; i += 1) {
        tab.contents.sendInputEvent({type: 'mouseDown', x: targetX, y: targetY, button, clickCount: i});
        tab.contents.sendInputEvent({type: 'mouseUp', x: targetX, y: targetY, button, clickCount: i});
      }
    }
    return {ok: true, channel: 'native', x: targetX, y: targetY, button, clickCount: count, hoverOnly, dragged: Boolean(dragTo)};
  }
  throw new Error('当前标签页不支持鼠标事件派发');
}

/** 构造自动化门面：工具层唯一能看到的接口面。 */
function createHost(ctx) {
  return {
    designBridge: ctx.deps.designBridge,
    defaultInteractiveSelector: DEFAULT_INTERACTIVE_SELECTOR,
    defaultClickSelector: DEFAULT_CLICK_SELECTOR,
    acquireState: () => ensureAutomationState(ctx),
    resolveTab: (state, tabId) => resolveAutomationTab(ctx, state, tabId),
    requireTab,
    createTab: state => createTab(ctx, state),
    /** 打开网页的落点判定（空白 → 同址 → 新开）：与 command.navigate 共用同一份规则。 */
    resolveOpenTarget: (state, url) => resolveOpenTarget(ctx, state, url),
    publish,
    listTabs: async () => snapshot(await ensureAutomationState(ctx)),
    activateTab: (state, tab) => {
      state.activeTabId = tab.id;
      applyLayout(ctx, state);
      return publish(state);
    },
    closeTab: (state, tab) => {
      const ids = [...state.tabs.keys()];
      const index = ids.indexOf(tab.id);
      destroyTab(ctx, state, tab);
      if (state.activeTabId === tab.id) state.activeTabId = ids[index + 1] ?? ids[index - 1] ?? '';
      if (!state.tabs.size) createTab(ctx, state);
      applyLayout(ctx, state);
      return publish(state);
    },
    loadUrl: (state, tab, url) => {
      load(ctx, state, tab, url);
      publish(state);
    },
    navigateHistory: (state, tab, action) => {
      const contents = tab.contents;
      if (!contents || contents.isDestroyed()) throw new Error('网页实例已销毁');
      if (action === 'back') {
        if (!contents.navigationHistory.canGoBack()) throw new Error('当前标签页无法后退');
        contents.navigationHistory.goBack();
      } else if (action === 'forward') {
        if (!contents.navigationHistory.canGoForward()) throw new Error('当前标签页无法前进');
        contents.navigationHistory.goForward();
      } else {
        if (!tab.url) throw new Error('当前标签页尚未打开任何地址');
        contents.reload();
      }
      publish(state);
    },
    waitForTabLoad: (tab, waitMs) => waitForTabLoad(tab, waitMs, ctx.deps.timeoutMs),
    withAgentControl,
    runScript: (tab, name, args) => runPageScript(tab.contents, name, args),
    evaluateScript: (tab, code) => runEvaluateScript(tab.contents, code),
    sleep: ms => new Promise(resolve => setTimeout(resolve, ms)),
    logs: tab => ({
      console: Array.isArray(tab.consoleLogs) ? tab.consoleLogs : [],
      network: Array.isArray(tab.networkLogs) ? tab.networkLogs : [],
    }),
    enableNetworkBodyCapture: tab => attachCdpNetworkTap(ctx, tab),
    disableNetworkBodyCapture: tab => detachCdpNetworkTap(tab),
    getPanelViewport: tab => {
      const bounds = typeof tab?.view?.getBounds === 'function' ? tab.view.getBounds() : null;
      return bounds && bounds.width > 0 && bounds.height > 0 ? {width: bounds.width, height: bounds.height} : null;
    },
    readActiveElement: async tab => {
      const contents = tab?.contents;
      const currentUrl = tab?.url || (typeof contents?.getURL === 'function' ? contents.getURL() : '');
      if (!currentUrl || !contents || contents.isDestroyed()) {
        return null;
      }
      try {
        return await Promise.race([
          runPageScript(contents, 'active-element', {}),
          new Promise(resolve => setTimeout(() => resolve(null), 150)),
        ]);
      } catch {
        return null;
      }
    },
    canInsertText: tab => typeof tab.contents?.insertText === 'function',
    focusContents: tab => {
      if (typeof tab.contents?.focus === 'function') tab.contents.focus();
    },
    insertText: (tab, text) => tab.contents.insertText(text),
    deleteContent: tab => {
      if (typeof tab.contents?.delete === 'function') {
        tab.contents.delete();
        return;
      }
      if (typeof tab.contents?.sendInputEvent === 'function') {
        tab.contents.sendInputEvent({type: 'keyDown', keyCode: 'Backspace'});
        tab.contents.sendInputEvent({type: 'keyUp', keyCode: 'Backspace'});
      }
    },
    pressEnter: tab => {
      if (typeof tab.contents?.sendInputEvent !== 'function') return;
      tab.contents.sendInputEvent({type: 'keyDown', keyCode: 'Return'});
      tab.contents.sendInputEvent({type: 'char', keyCode: 'Return'});
      tab.contents.sendInputEvent({type: 'keyUp', keyCode: 'Return'});
    },
    canCdpInsert: tab => Boolean(tab.contents?.debugger),
    cdpInsertText: (tab, text) => withDebugger(tab.contents, dbg => dbg.sendCommand('Input.insertText', {text})),
    canSendInputEvent: tab => typeof tab.contents?.sendInputEvent === 'function',
    /** 原生输入只在视图与宿主窗口都可见时才可靠：幕后或托盘隐藏时 Chromium 会吞掉原生输入。 */
    isViewVisible: tab => isHostViewVisible(tab),
    canCdpSendKey: tab => Boolean(tab?.contents?.debugger && typeof tab.contents.debugger.sendCommand === 'function'),
    /** 走 CDP 派键：与原生通道等价的可信输入，但不需要视图可见。 */
    cdpSendKey: async (tab, key, modifiers) => {
      const events = toCdpKeyEvents(key, modifiers);
      await withDebugger(tab.contents, async dbg => {
        for (const event of events) await dbg.sendCommand('Input.dispatchKeyEvent', event);
      });
    },
    sendKey: (tab, keyCode, modifiers) => {
      tab.contents.sendInputEvent({type: 'keyDown', keyCode, modifiers});
      if (keyCode.length === 1 || keyCode === 'Return') {
        tab.contents.sendInputEvent({type: 'char', keyCode, modifiers});
      }
      tab.contents.sendInputEvent({type: 'keyUp', keyCode, modifiers});
    },
    dispatchHover: async (tab, x, y) => {
      if (typeof tab.contents?.sendInputEvent !== 'function') return;
      tab.contents.sendInputEvent({type: 'mouseMove', x, y});
      await new Promise(resolve => setTimeout(resolve, 80));
    },
    canDispatchMouse: tab => typeof tab?.contents?.sendInputEvent === 'function'
      || Boolean(tab?.contents?.debugger && typeof tab.contents.debugger.sendCommand === 'function'),
    dispatchMouse: (tab, options) => dispatchMouse(tab, options),
    supportsObserveWait: true,
    getTabById: (state, tabId) => state?.tabs?.get?.(tabId) || null,
    withCdpSession: async (tab, fn) => {
      const dbg = tab?.contents?.debugger;
      if (!dbg || typeof dbg.sendCommand !== 'function') return fn();
      return withDebugger(tab.contents, () => fn());
    },
    captureSnapshot: async (tab, {limit = 40} = {}) => {
      const contents = tab?.contents;
      if (!contents || contents.isDestroyed?.()) return null;
      const canRun = typeof contents.executeJavaScriptInIsolatedWorld === 'function'
        || typeof contents.executeJavaScript === 'function';
      if (!canRun) return null;
      try {
        const res = await Promise.race([
          runPageScript(contents, 'query', {
            customSelector: '',
            maxItems: limit,
            defaultSelector: DEFAULT_INTERACTIVE_SELECTOR,
            includeDetails: false,
          }),
          new Promise(resolve => setTimeout(() => resolve(null), 1500)),
        ]);
        if (!res || typeof res !== 'object' || !Array.isArray(res.elements)) return null;
        return res;
      } catch {
        return null;
      }
    },
    beginNavigationWatch,
    captureScreenshot: (tab, options) => captureScreenshot(tab, options, ctx.deps.nativeImage),
    saveScreenshot,
  };
}

/** 会话内视图：所有入口都带上当前会话号，用于隔离判定与列表过滤。 */
function createScopedHost(ctx, baseHost, sessionId = '') {
  return {
    ...baseHost,
    resolveTab: (state, tabId) => resolveAutomationTab(ctx, state, tabId, sessionId),
    requireTab: (state, tabId) => {
      const target = requireTab(state, tabId);
      assertTabSession(target, sessionId);
      return target;
    },
    createTab: (state, opts = {}) => createTab(ctx, state, {
      ...opts,
      ownerSessionId: sessionId || opts.ownerSessionId || '',
      openedByAgent: Boolean(sessionId || opts.openedByAgent),
    }),
    resolveOpenTarget: (state, url) => {
      if (!sessionId) return resolveOpenTarget(ctx, state, url);
      const active = state.tabs.get(state.activeTabId);
      if (active && active.ownerSessionId === sessionId && (!active.url || active.url === url)) return active;
      for (const candidate of state.tabs.values()) {
        if (candidate.ownerSessionId === sessionId && candidate.url === url) return candidate;
      }
      if (active && !active.ownerSessionId && !active.url) {
        active.ownerSessionId = sessionId;
        active.openedByAgent = true;
        return active;
      }
      return createTab(ctx, state, {ownerSessionId: sessionId, openedByAgent: true});
    },
    listTabs: async () => {
      const snap = snapshot(await ensureAutomationState(ctx));
      if (!sessionId) return snap;
      return {...snap, tabs: snap.tabs.filter(item => !item.ownerSessionId || item.ownerSessionId === sessionId)};
    },
    withAgentControl: async (tab, fn) => {
      assertTabSession(tab, sessionId);
      return withAgentControl(tab, fn);
    },
  };
}

/** 按 MCP 工具注册表铺出自动化方法表，方法名与工具 method 一一对应。 */
function buildAutomation(ctx) {
  const baseHost = createHost(ctx);
  const tools = listTools(false);
  const automation = {};
  for (const tool of tools) {
    if (!tool.method) continue;
    automation[tool.method] = (args = {}) => tool.run(createScopedHost(ctx, baseHost, normalizeSessionId(args?.sessionId)), args);
  }
  const tabsTool = tools.find(tool => tool.name === 'browser_tabs');
  automation.listTabs = (args = {}) => tabsTool.run(createScopedHost(ctx, baseHost, normalizeSessionId(args?.sessionId)), {action: 'list'});
  automation.activateTab = args => {
    const parsed = typeof args === 'string' ? {tabId: args} : (args || {});
    return tabsTool.run(createScopedHost(ctx, baseHost, normalizeSessionId(parsed.sessionId)), {action: 'activate', tabId: parsed.tabId});
  };
  automation.closeTab = args => {
    const parsed = typeof args === 'string' ? {tabId: args} : (args || {});
    return tabsTool.run(createScopedHost(ctx, baseHost, normalizeSessionId(parsed.sessionId)), {action: 'close', tabId: parsed.tabId});
  };
  return automation;
}

module.exports = {ensureAutomationState, buildAutomation, createHost, createScopedHost, withDebugger};
