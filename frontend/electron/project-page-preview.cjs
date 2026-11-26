/** 标签与网页实例由主进程持有，远程内容不能继承主页面的系统能力。 */
const {randomUUID} = require('node:crypto');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const {buildPageScript, runPageScript} = require('./mcp/page-scripts.cjs');
const {toCdpKeyEvents} = require('./mcp/keymap.cjs');
const {resolveOpenTarget: resolveOpenTargetWith} = require('./browser-open-target.cjs');
const {MAX_LOG_ENTRIES, normalizeConsoleLevel, appendRingBuffer, normalizeHeaders, resolveContentType, MAX_STORED_RESPONSE_BODY_CHARS} = require('./mcp/logs.cjs');
const {listTools} = require('./mcp/registry.cjs');
const CHANNELS = Object.freeze({
  command: 'project-page:command',
  layout: 'project-page:layout',
  labels: 'project-page:labels',
  event: 'project-page:event',
  showWithAgent: 'project-page:show-with-agent',
  ensureOpen: 'project-page:ensure-open',
});
const PARTITION = 'persist:lingxi-project-pages';
const PROJECT_PAGE_LOAD_TIMEOUT_MS = 15000;
/** 原生视图底色与面板 `--file-bg` 对齐，避免暗色模式下重排或重绘瞬间透出默认白底。 */
const VIEW_BG_COLORS = Object.freeze({dark: '#0c0c0c', light: '#ffffff'});
/** 右键菜单兜底文案：渲染层来不及推送语言时，菜单也只能是单语言，不能中英混排。 */
const DEFAULT_MENU_LABELS = Object.freeze({
  showWithAgent: '让 Agent 分析此页面',
  showWithAgentWithSelection: '让 Agent 分析选中文本与页面',
  back: '后退',
  forward: '前进',
  reload: '重新加载',
});
const MENU_LABEL_KEYS = Object.keys(DEFAULT_MENU_LABELS);

const DEFAULT_INTERACTIVE_SELECTOR = [
  'a',
  'button',
  'input:not([type="hidden"])',
  'textarea',
  'select',
  'summary',
  '[contenteditable="true"]',
  '[contenteditable=""]',
  '[role="button"]',
  '[role="link"]',
  '[role="tab"]',
  '[role="menuitem"]',
  '[role="option"]',
  '[role="checkbox"]',
  '[role="radio"]',
  '[role="switch"]',
  '[role="combobox"]',
  '[role="textbox"]',
  '[role="searchbox"]',
  '[tabindex]:not([tabindex="-1"])',
].join(', ');

const DEFAULT_CLICK_SELECTOR = [
  'button',
  'a',
  'summary',
  'input[type="button"]',
  'input[type="submit"]',
  'input[type="reset"]',
  'input[type="checkbox"]',
  'input[type="radio"]',
  '[role="button"]',
  '[role="link"]',
  '[role="tab"]',
  '[role="menuitem"]',
  '[role="option"]',
  '[role="checkbox"]',
  '[role="radio"]',
  '[role="switch"]',
  '[tabindex]:not([tabindex="-1"])',
].join(', ');

/**
 * browser_query 的页面脚本。
 *
 * <p>脚本体在 electron/page-scripts/query.js：这里只保留入口名，既有调用点与测试继续可用。</p>
 */
function buildQueryScript({customSelector = '', maxItems = 40, defaultSelector = DEFAULT_INTERACTIVE_SELECTOR} = {}) {
  return buildPageScript('query', {customSelector, maxItems, defaultSelector});
}

function normalizeMenuLabels(request) {
  const labels = {...DEFAULT_MENU_LABELS};
  if (!request || typeof request !== 'object') return labels;
  for (const key of MENU_LABEL_KEYS) {
    const value = request[key];
    if (typeof value === 'string' && value.trim() && value.length <= 200) labels[key] = value.trim();
  }
  return labels;
}

function normalizeTargetUrl(value) {
  if (typeof value !== 'string' || !value.trim()) throw new Error('目标页面地址不能为空');
  let url;
  try { url = new URL(value.trim()); } catch { throw new Error('目标页面地址格式不正确'); }
  if (!['http:', 'https:'].includes(url.protocol)) throw new Error('页面地址必须使用 http/https 协议');
  if (url.username || url.password) throw new Error('页面地址不能包含账号密码');
  return url.href;
}

function normalizeTargetOrigin(value) {
  return new URL(normalizeTargetUrl(value)).origin;
}

function normalizeGeneration(value) {
  if (!Number.isSafeInteger(value) || value <= 0) throw new Error('页面预览序号不正确');
  return value;
}

function normalizeLayout(request) {
  const bounds = request && request.bounds;
  if (!bounds || !['x', 'y', 'width', 'height'].every(key => Number.isFinite(bounds[key]) && Math.abs(bounds[key]) <= 100000)) {
    throw new Error('页面预览区域尺寸不正确');
  }
  if (bounds.width < 0 || bounds.height < 0 || typeof request.visible !== 'boolean') throw new Error('页面预览区域状态不正确');
  return {visible: request.visible, bounds: {
    x: Math.round(bounds.x), y: Math.round(bounds.y), width: Math.round(bounds.width), height: Math.round(bounds.height),
  }};
}

const DEFAULT_SCREENSHOT_VIEWPORT = Object.freeze({width: 1280, height: 800});
/**
 * 幕后宿主窗口里的视图尺寸：面板收起时网页按这块桌面视口排版。
 *
 * <p>视图必须挂在一个不显示的窗口里才有真实视口——留在主窗口里一旦不可见，
 * Chromium 就把视口算成 0×0。</p>
 */
const HIDDEN_VIEW_SIZE = Object.freeze({width: 1280, height: 800});
function readPngDimensions(buffer) {
  if (!Buffer.isBuffer(buffer) || buffer.length < 24) return null;
  if (buffer.subarray(12, 16).toString('ascii') !== 'IHDR') return null;
  return {width: buffer.readUInt32BE(16), height: buffer.readUInt32BE(20)};
}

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

function registerProjectPagePreview({ipcMain, getWindow, WebContentsView, session, Menu, nativeTheme, nativeImage, designBridge = null, createOffstageHost = null, timeoutMs = PROJECT_PAGE_LOAD_TIMEOUT_MS}) {
  const states = new Map();
  const tabsByContentsId = new Map();
  const pendingRequests = new Map();
  let networkSeq = 0;
  const nextRequestId = () => `req-${++networkSeq}`;
  let previewSession;
  /** 面板收起时承载标签视图的隐藏窗口（懒建，随 close 销毁）。 */
  let offstageHost = null;
  // 菜单文案由渲染层按当前语言推送，主进程不做翻译。
  let menuLabels = DEFAULT_MENU_LABELS;
  let darkTheme = Boolean(nativeTheme?.shouldUseDarkColors);

  const applyViewTheme = view => {
    if (typeof view?.setBackgroundColor === 'function') {
      view.setBackgroundColor(darkTheme ? VIEW_BG_COLORS.dark : VIEW_BG_COLORS.light);
    }
  };

  const clearTimer = tab => { clearTimeout(tab.timer); tab.timer = undefined; };
  const clearAgentOverlayTimer = tab => { clearTimeout(tab.agentOverlayTimer); tab.agentOverlayTimer = undefined; };
  const isAgentGlowActive = tab => Boolean(tab?.openedByAgent && !tab?.agentGlowDismissed);
  const syncAgentOverlay = async (tab, {forceHide = false, waitForPaint = false} = {}) => {
    const contents = tab?.contents;
    if (!contents || contents.isDestroyed() || typeof contents.executeJavaScript !== 'function') return;
    // 空白新标签页尚未加载任何文档时 executeJavaScript 可能永不 resolve，直接跳过注入。
    const currentUrl = tab.url || (typeof contents.getURL === 'function' ? contents.getURL() : '');
    if (!currentUrl) return;
    const lockedByAgent = !forceHide && !tab.agentPaused && (isAgentGlowActive(tab) || Boolean(tab.agentBusy));
    const glowVisible = !forceHide && isAgentGlowActive(tab);
    const busyVisible = !forceHide && Boolean(tab.agentBusy);
    const shieldVisible = lockedByAgent && !tab.agentDispatching;
    const script = `(() => {
      const HOST_ID = '__lingxi_agent_overlay_host__';
      const glowVisible = ${glowVisible};
      const busyVisible = ${busyVisible};
      const shieldVisible = ${shieldVisible};
      window.__lingxiAgentShieldActive = shieldVisible;
      if (!window.__lingxiAgentInputGuardInstalled) {
        window.__lingxiAgentInputGuardInstalled = true;
        const blockIfShielded = e => {
          if (!window.__lingxiAgentShieldActive) return;
          e.preventDefault();
          e.stopPropagation();
          e.stopImmediatePropagation();
        };
        for (const evt of ['keydown', 'keypress', 'keyup', 'mousedown', 'mouseup', 'click', 'dblclick', 'contextmenu', 'wheel', 'touchstart']) {
          window.addEventListener(evt, blockIfShielded, true);
        }
      }
      if (!glowVisible && !busyVisible) {
        try { document.querySelectorAll('[data-lx-agent-flash]').forEach(n => n.remove()); } catch {}
      }
      const existing = document.getElementById(HOST_ID);
      if (!glowVisible && !busyVisible) {
        if (existing) existing.remove();
        if (${Boolean(waitForPaint)} && typeof requestAnimationFrame === 'function') {
          return new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(() => resolve())));
        }
        return;
      }
      const rootEl = document.documentElement || document.body;
      if (!rootEl) return;
      let host = existing;
      if (!host) {
        host = document.createElement('div');
        host.id = HOST_ID;
        host.setAttribute('aria-hidden', 'true');
        host.style.cssText = 'position:fixed;inset:0;z-index:2147483647;pointer-events:none;margin:0;padding:0;border:0;background:transparent;';
        const shadow = host.attachShadow({ mode: 'closed' });
        shadow.innerHTML = \`
          <style>
            @keyframes lingxi-ring-pulse {
              0%, 100% {
                box-shadow:
                  inset 0 0 18px 2px rgba(59, 130, 246, 0.32),
                  inset 0 0 56px 12px rgba(37, 99, 235, 0.22),
                  inset 0 0 110px 24px rgba(59, 130, 246, 0.12);
              }
              50% {
                box-shadow:
                  inset 0 0 24px 4px rgba(96, 165, 250, 0.45),
                  inset 0 0 72px 18px rgba(59, 130, 246, 0.30),
                  inset 0 0 130px 32px rgba(37, 99, 235, 0.16);
              }
            }
            @keyframes lingxi-spin {
              to { transform: rotate(360deg); }
            }
            .shield {
              position: fixed;
              inset: 0;
              pointer-events: auto;
              background: transparent;
              cursor: not-allowed;
            }
            .ring {
              position: fixed;
              inset: 0;
              pointer-events: none;
              animation: lingxi-ring-pulse 2.4s ease-in-out infinite;
            }
            .banner {
              position: fixed;
              top: 14px;
              left: 50%;
              transform: translateX(-50%);
              display: inline-flex;
              align-items: center;
              gap: 8px;
              padding: 6px 14px;
              border-radius: 9999px;
              background: rgba(10, 10, 10, 0.86);
              border: 1px solid rgba(255, 255, 255, 0.55);
              box-shadow: 0 6px 20px rgba(0, 0, 0, 0.28);
              backdrop-filter: blur(8px);
              color: #f4f4f5;
              font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", "Microsoft YaHei", sans-serif;
              font-size: 12px;
              font-weight: 500;
              letter-spacing: 0.02em;
              white-space: nowrap;
              pointer-events: none;
              user-select: none;
            }
            .spinner {
              width: 12px;
              height: 12px;
              border-radius: 50%;
              border: 1.8px solid rgba(147, 197, 253, 0.35);
              border-top-color: #60a5fa;
              animation: lingxi-spin 0.75s linear infinite;
              flex-shrink: 0;
            }
          </style>
          <div class="shield" data-role="shield"></div>
          <div class="ring" data-role="ring"></div>
          <div class="banner" data-role="banner">
            <span class="spinner" data-role="spinner"></span>
            <span class="idle-dot" data-role="idle-dot" style="display:none;width:7px;height:7px;border-radius:50%;background:#60a5fa;box-shadow:0 0 6px rgba(96,165,250,0.8);flex-shrink:0;"></span>
            <span data-role="banner-text">浏览器正在被 LingXi 操控</span>
          </div>
        \`;
        host.__lingxiShadow = shadow;
        rootEl.appendChild(host);
      }
      host.style.pointerEvents = shieldVisible ? 'auto' : 'none';
      const shadow = host.__lingxiShadow;
      if (shadow) {
        const shield = shadow.querySelector('[data-role="shield"]');
        const ring = shadow.querySelector('[data-role="ring"]');
        const banner = shadow.querySelector('[data-role="banner"]');
        const spinner = shadow.querySelector('[data-role="spinner"]');
        const idleDot = shadow.querySelector('[data-role="idle-dot"]');
        const bannerText = shadow.querySelector('[data-role="banner-text"]');
        const showBanner = busyVisible || ${lockedByAgent};
        if (shield) shield.style.display = shieldVisible ? 'block' : 'none';
        if (ring) ring.style.display = glowVisible ? 'block' : 'none';
        if (banner) banner.style.display = showBanner ? 'inline-flex' : 'none';
        if (spinner) spinner.style.display = busyVisible ? 'inline-block' : 'none';
        if (idleDot) idleDot.style.display = !busyVisible && ${lockedByAgent} ? 'inline-block' : 'none';
        if (bannerText) bannerText.textContent = busyVisible ? 'LingXi 正在操作页面' : 'LingXi 接管中 · 点击「人工接管」可操作';
      }
    })()`;
    try {
      await Promise.race([
        contents.executeJavaScript(script, true),
        new Promise(resolve => setTimeout(resolve, 250)),
      ]);
    } catch {
      // 忽略页面尚未就绪或已销毁时的注入异常
    }
  };
  const beginAgentControl = tab => {
    clearAgentOverlayTimer(tab);
    tab.agentBusy = true;
    void syncAgentOverlay(tab);
  };
  const endAgentControl = (tab, holdMs = 800) => {
    clearAgentOverlayTimer(tab);
    tab.agentOverlayTimer = setTimeout(() => {
      tab.agentOverlayTimer = undefined;
      tab.agentBusy = false;
      void syncAgentOverlay(tab);
    }, holdMs);
  };

  const destroyTab = (state, tab) => {
    state.tabs.delete(tab.id);
    if (tab.contents && tab.contents.id !== undefined) {
      tabsByContentsId.delete(tab.contents.id);
    }
    if (Array.isArray(tab.agentResumeWaiters) && tab.agentResumeWaiters.length > 0) {
      for (const waiter of tab.agentResumeWaiters) {
        waiter.reject(new Error('网页标签已关闭，人工接管等待已取消'));
      }
      tab.agentResumeWaiters = [];
    }
    clearTimer(tab);
    clearAgentOverlayTimer(tab);
    // 视图可能正挂在幕后宿主窗口里：从它真正的父容器上摘，别写死主窗口
    const parent = tab.parent ?? state.window;
    if (parent && typeof parent.isDestroyed === 'function' && !parent.isDestroyed()) {
      parent.contentView.removeChildView(tab.view);
    }
    if (!tab.contents.isDestroyed()) tab.contents.close({waitForBeforeUnload: false});
  };
  const escapeBookmarkHtml = value => String(value ?? '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
  const sanitizeBookmarkFavicon = url => {
    const raw = typeof url === 'string' ? url.trim() : '';
    return /^(https?:\/\/|data:image\/)/i.test(raw) ? raw : '';
  };
  const sendBookmarksAction = (state, action, url) => {
    if (!state.host.isDestroyed()) {
      state.host.send(CHANNELS.event, {
        type: 'bookmarks-action',
        generation: state.generation,
        action,
        ...(url ? {url} : {}),
      });
    }
  };
  const destroyBookmarksOverlay = state => {
    const view = state.bookmarksView;
    if (!view) return;
    state.bookmarksView = null;
    state.bookmarksItems = [];
    if (state.bookmarksBlur && state.window && !state.window.isDestroyed?.() && typeof state.window.removeListener === 'function') {
      state.window.removeListener('blur', state.bookmarksBlur);
    }
    state.bookmarksBlur = null;
    try { state.window?.contentView?.removeChildView(view); } catch {}
    try {
      if (view.webContents && !view.webContents.isDestroyed() && typeof view.webContents.close === 'function') {
        view.webContents.close();
      }
    } catch {}
  };
  const computeBookmarksOverlayBounds = (state, anchor, count) => {
    const scale = state.host.getZoomFactor() || 1;
    const [contentWidth, contentHeight] = state.window.getContentSize();
    const cssWidth = Math.max(200, Math.floor(contentWidth / scale));
    const boxWidth = Math.min(268, Math.max(180, cssWidth - 32));
    const listHeight = count > 0 ? Math.min(220, count * 44 + 8) : 54;
    const boxHeight = 36 + listHeight;
    const right = Number.isFinite(anchor?.right) ? anchor.right : cssWidth - 16;
    const top = Number.isFinite(anchor?.top) ? anchor.top : 84;
    const left = Math.max(16, Math.min(cssWidth - boxWidth - 16, right - boxWidth));
    const x = Math.max(0, Math.round(left * scale));
    const y = Math.max(0, Math.round(top * scale));
    const width = Math.max(120, Math.round(boxWidth * scale));
    const height = Math.max(48, Math.min(Math.max(48, contentHeight - y - 8), Math.round(boxHeight * scale)));
    return {x, y, width, height};
  };
  const buildBookmarksOverlayHtml = (items, labels, isDark) => {
    const bg = isDark ? '#18181b' : '#ffffff';
    const ink = isDark ? '#f4f4f5' : '#18181b';
    const muted = isDark ? '#a1a1aa' : '#71717a';
    const line = isDark ? '#27272a' : '#e4e4e7';
    const hover = isDark ? '#27272a' : '#f4f4f5';
    const title = escapeBookmarkHtml(labels?.title || 'Bookmarks');
    const emptyText = escapeBookmarkHtml(labels?.emptyText || 'No bookmarks');
    const removeTpl = String(labels?.removeLabel || 'Remove {name}');
    const rowsHtml = items.length
      ? `<div class="list">${items.map((item, idx) => {
          const itemTitle = escapeBookmarkHtml(item.title || item.url);
          const itemUrl = escapeBookmarkHtml(item.url);
          const removeAria = escapeBookmarkHtml(removeTpl.replace('{name}', item.title || item.url));
          const fav = sanitizeBookmarkFavicon(item.favicon);
          const globeSvg = '<svg class="globe" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" aria-hidden="true"><circle cx="12" cy="12" r="9"/><path d="M3 12h18M12 3c5 5 5 13 0 18-5-5-5-13 0-18"/></svg>';
          const iconHtml = fav
            ? `<img class="fav" src="${escapeBookmarkHtml(fav)}" alt="" referrerpolicy="no-referrer" onerror="this.style.display='none';this.nextElementSibling.style.display='block'">${globeSvg.replace('class="globe"', 'class="globe" style="display:none"')}`
            : globeSvg;
          return `<div class="row"><button type="button" class="open" title="${itemUrl}" onclick="location.href='lingxi-bookmark://open?i=${idx}'">${iconHtml}<span class="meta"><span class="name">${itemTitle}</span><span class="url">${itemUrl}</span></span></button><button type="button" class="remove" aria-label="${removeAria}" onclick="event.stopPropagation();location.href='lingxi-bookmark://remove?i=${idx}'">×</button></div>`;
        }).join('')}</div>`
      : `<div class="empty">${emptyText}</div>`;
    return `<!doctype html><html><head><meta charset="utf-8"><style>
      *{box-sizing:border-box}html,body{margin:0;padding:0;width:100%;height:100%;overflow:hidden;background:transparent;font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,sans-serif;color:${ink}}
      .card{width:100%;height:100%;display:flex;flex-direction:column;background:${bg};border:1px solid ${line};border-radius:10px;overflow:hidden}
      .hdr{display:flex;align-items:center;justify-content:space-between;padding:8px 12px;font-size:12px;font-weight:600;color:${muted};border-bottom:1px solid ${line};flex-shrink:0}
      .cnt{font-weight:500}
      .list{flex:1;overflow-y:auto;padding:4px;display:flex;flex-direction:column;gap:2px}
      .row{display:flex;align-items:center;gap:4px;border-radius:7px;padding-right:4px}
      .row:hover{background:${hover}}
      .open{display:flex;align-items:center;gap:8px;flex:1;min-width:0;padding:6px 8px;border:0;background:transparent;color:inherit;text-align:left;cursor:pointer;font:inherit}
      .fav,.globe{width:15px;height:15px;flex-shrink:0}
      .fav{border-radius:3px;object-fit:contain}
      .globe{color:${muted}}
      .meta{display:flex;flex-direction:column;min-width:0;flex:1;gap:1px}
      .name{font-size:12px;font-weight:500;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
      .url{font-size:11px;color:${muted};overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
      .remove{display:grid;place-items:center;width:20px;height:20px;padding:0;border:0;border-radius:6px;background:transparent;color:${muted};cursor:pointer;font-size:15px;line-height:1;flex-shrink:0}
      .remove:hover{background:${line};color:${ink}}
      .empty{padding:18px 12px;text-align:center;font-size:12px;color:${muted}}
    </style></head><body><div class="card" role="region" aria-label="${title}"><div class="hdr"><span>${title}</span><span class="cnt">${items.length}</span></div>${rowsHtml}</div><script>addEventListener('keydown',e=>{if(e.key==='Escape')location.href='lingxi-bookmark://close';});</script></body></html>`;
  };
  const openBookmarksOverlay = (state, request) => {
    destroyBookmarksOverlay(state);
    const items = Array.isArray(request.bookmarks)
      ? request.bookmarks.filter(item => item && typeof item.url === 'string' && item.url.trim())
      : [];
    const labels = request.labels && typeof request.labels === 'object' ? request.labels : {};
    const isDark = Boolean(request.isDark);
    const view = new WebContentsView({webPreferences: {nodeIntegration: false, contextIsolation: true, sandbox: true}});
    if (typeof view.setBackgroundColor === 'function') {
      view.setBackgroundColor(isDark ? '#18181b' : '#ffffff');
    }
    state.bookmarksView = view;
    state.bookmarksItems = items;
    state.bookmarksAnchor = request.anchor;
    state.bookmarksLabels = labels;
    state.bookmarksIsDark = isDark;
    state.bookmarksBlur = () => {
      if (state.bookmarksView === view) {
        destroyBookmarksOverlay(state);
        sendBookmarksAction(state, 'close');
      }
    };
    if (typeof state.window?.on === 'function') {
      state.window.on('blur', state.bookmarksBlur);
    }
    view.webContents.on('will-navigate', (event, navUrl) => {
      if (!navUrl.startsWith('lingxi-bookmark://')) return;
      event.preventDefault();
      if (state.bookmarksView !== view) return;
      try {
        const parsed = new URL(navUrl);
        const action = parsed.hostname;
        if (action === 'close') {
          destroyBookmarksOverlay(state);
          sendBookmarksAction(state, 'close');
          return;
        }
        const index = Number(parsed.searchParams.get('i'));
        const target = Number.isInteger(index) ? state.bookmarksItems[index] : null;
        if (!target) return;
        if (action === 'open') {
          destroyBookmarksOverlay(state);
          sendBookmarksAction(state, 'open', target.url);
        } else if (action === 'remove') {
          state.bookmarksItems = state.bookmarksItems.filter((_, i) => i !== index);
          sendBookmarksAction(state, 'remove', target.url);
          const nextBounds = computeBookmarksOverlayBounds(state, state.bookmarksAnchor, state.bookmarksItems.length);
          view.setBounds(nextBounds);
          const nextHtml = buildBookmarksOverlayHtml(state.bookmarksItems, state.bookmarksLabels, state.bookmarksIsDark);
          void view.webContents.loadURL(`data:text/html;charset=utf-8,${encodeURIComponent(nextHtml)}`);
        }
      } catch {}
    });
    state.window.contentView.addChildView(view);
    view.setBounds(computeBookmarksOverlayBounds(state, request.anchor, items.length));
    view.setVisible(true);
    const html = buildBookmarksOverlayHtml(items, labels, isDark);
    void view.webContents.loadURL(`data:text/html;charset=utf-8,${encodeURIComponent(html)}`);
  };
  const destroyTabs = state => {
    destroyBookmarksOverlay(state);
    for (const tab of [...state.tabs.values()]) destroyTab(state, tab);
    state.activeTabId = '';
  };
  const release = state => {
    destroyTabs(state);
    state.host.removeListener('destroyed', state.release);
    state.host.removeListener('did-start-navigation', state.hostNavigation);
    states.delete(state.key);
  };
  const assertSender = event => {
    const window = getWindow();
    if (!window || window.isDestroyed() || event.sender !== window.webContents || !event.senderFrame || event.senderFrame !== window.webContents.mainFrame) {
      throw new Error('页面预览只能从主窗口主框架发起');
    }
    return window;
  };
  const getState = window => {
    let state = states.get(window.webContents.id);
    if (!state) {
      const host = window.webContents;
      state = {key: host.id, window, host, generation: 0, revision: 0, closed: true, ensureOpenSent: false, tabs: new Map(), activeTabId: '', layout: null};
      state.release = () => release(state);
      state.hostNavigation = (_event, _url, inPlace, mainFrame) => { if (mainFrame && !inPlace) release(state); };
      host.once('destroyed', state.release);
      host.on('did-start-navigation', state.hostNavigation);
      states.set(host.id, state);
    }
    return state;
  };
  const snapshot = state => ({
    generation: state.generation, revision: ++state.revision, activeTabId: state.activeTabId,
    tabs: [...state.tabs.values()].map(tab => ({
      id: tab.id, url: tab.url, title: tab.title, favicon: tab.favicon,
      loadState: tab.loadState, isLoading: tab.isLoading, errorCode: tab.errorCode, errorDescription: tab.errorDescription,
      canGoBack: !tab.contents.isDestroyed() && tab.contents.navigationHistory.canGoBack(),
      canGoForward: !tab.contents.isDestroyed() && tab.contents.navigationHistory.canGoForward(),
      agentGlowActive: isAgentGlowActive(tab),
      agentBusy: Boolean(tab.agentBusy),
      agentPaused: Boolean(tab.agentPaused),
      ownerSessionId: tab.ownerSessionId || '',
    })),
  });
  const publish = state => {
    const value = snapshot(state);
    if (!state.host.isDestroyed()) state.host.send(CHANNELS.event, value);
    return value;
  };
  /**
   * 幕后宿主窗口：面板收起后，标签的原生视图搬到这里继续渲染。
   *
   * <p>为什么必须换窗口：视图在主窗口里一旦不可见（或被摆到窗口外），Chromium 会把它的视口
   * 算成 0×0，页面按零尺寸排版——懒加载不触发、`IntersectionObserver` 与响应式断点全错，
   * 截图也是空的。而用 CDP 的 `Emulation.setDeviceMetricsOverride` / `enableDeviceEmulation`
   * 去补，实测在隐藏视图上会直接把浏览器进程卡死（Promise 永不返回）。
   * 挂在隐藏窗口里的视图则一直保持真实视口，窗口本身不显示，用户看不到。</p>
   */
  const offstageHostWindow = () => {
    if (offstageHost && !offstageHost.isDestroyed()) return offstageHost;
    offstageHost = createOffstageHost ? createOffstageHost(HIDDEN_VIEW_SIZE) : null;
    return offstageHost;
  };

  /** 换宿主：先摘再挂，免得同一视图同时挂在两个窗口里。 */
  const reparentView = (state, tab, parent) => {
    const current = tab.parent ?? state.window;
    if (current === parent) return;
    if (current && typeof current.isDestroyed === 'function' && !current.isDestroyed()) {
      try { current.contentView.removeChildView(tab.view); } catch {}
    }
    try { parent.contentView.addChildView(tab.view); } catch {}
    tab.parent = parent;
  };

  /**
   * 按面板矩形摆放原生视图；面板收起时把视图搬进幕后宿主窗口。
   *
   * <p>{@code tab.offstage} 是「对用户不可见」的唯一判据：输入通道据此决定走原生还是 CDP，
   * 截图据此决定去哪儿量视口。视图的 {@code getVisible()} 不能当依据。</p>
   */
  const applyLayout = state => {
    const scale = state.host.getZoomFactor();
    const [width, height] = state.window.getContentSize();
    const rect = state.layout?.bounds ?? {x: 0, y: 0, width: 0, height: 0};
    const panelVisible = Boolean(state.layout?.visible);
    const x = Math.max(0, Math.min(width, Math.round(rect.x * scale)));
    const y = Math.max(0, Math.min(height, Math.round(rect.y * scale)));
    const right = Math.max(x, Math.min(width, Math.round((rect.x + rect.width) * scale)));
    const bottom = Math.max(y, Math.min(height, Math.round((rect.y + rect.height) * scale)));
    const host = panelVisible ? state.window : offstageHostWindow();
    if (host && host !== state.window) {
      // 屏幕外真正显示出来才有合成帧（截图靠它）；不抢焦点、不进任务栏，用户看不到
      if (typeof host.isVisible === 'function' && !host.isVisible()) host.showInactive();
    } else if (offstageHost && !offstageHost.isDestroyed() && offstageHost.isVisible()) {
      offstageHost.hide();
    }
    for (const tab of state.tabs.values()) {
      tab.offstage = !panelVisible;
      if (!host) {
        tab.view.setBounds({x, y, width: right - x, height: bottom - y});
        tab.view.setVisible(Boolean(panelVisible && tab.id === state.activeTabId && tab.url && right > x && bottom > y));
        continue;
      }
      reparentView(state, tab, host);
      if (panelVisible) {
        tab.view.setBounds({x, y, width: right - x, height: bottom - y});
        tab.view.setVisible(Boolean(tab.id === state.activeTabId && tab.url && right > x && bottom > y));
      } else {
        tab.view.setBounds({x: 0, y: 0, width: HIDDEN_VIEW_SIZE.width, height: HIDDEN_VIEW_SIZE.height});
        tab.view.setVisible(true);
      }
    }
    if (state.bookmarksView && !panelVisible) {
      destroyBookmarksOverlay(state);
      sendBookmarksAction(state, 'close');
    }
  };
  const requireTab = (state, id) => {
    const tab = state.tabs.get(id);
    if (!tab) throw new Error('网页标签已关闭，请重新打开');
    return tab;
  };
  const capturePageHtml = async contents => {
    if (!contents || (typeof contents.isDestroyed === 'function' && contents.isDestroyed())
      || typeof contents.executeJavaScript !== 'function') {
      return '';
    }
    try {
      const result = await contents.executeJavaScript(
        'document.documentElement ? document.documentElement.outerHTML : ""',
      );
      return typeof result === 'string' ? result : '';
    } catch {
      return '';
    }
  };
  const captureShowWithAgentPayload = async (tab, selectionText) => {
    const [image, html] = await Promise.all([
      tab.contents.capturePage(),
      capturePageHtml(tab.contents),
    ]);
    return {
      tabId: tab.id,
      url: tab.url,
      title: tab.title,
      selectionText: typeof selectionText === 'string' ? selectionText.trim() : '',
      imageBuffer: image.toPNG(),
      html,
    };
  };
  const load = (state, tab, url, options) => {
    tab.url = normalizeTargetUrl(url);
    tab.committedNavigation = false;
    applyViewTheme(tab.view);
    // 先把非零视口与可见性落到原生视图再发起导航，否则隐藏态的新视图会让页面首屏脚本读到 0x0 视口。
    applyLayout(state);
    // 加载失败以原生事件为准，取消旧导航产生的 Promise 拒绝不能污染新页面。
    void tab.contents.loadURL(tab.url, options).catch(() => undefined);
  };

  const createTab = (state, {url, background = false, options, ownerSessionId = '', openedByAgent = false} = {}) => {
    if (!previewSession) {
      previewSession = session.fromPartition(PARTITION);
      previewSession.setPermissionRequestHandler((_contents, _permission, callback) => callback(false));
      previewSession.setPermissionCheckHandler(() => false);
      previewSession.on('will-download', event => event.preventDefault());
      if (previewSession.webRequest && typeof previewSession.webRequest.onBeforeRequest === 'function') {
        previewSession.webRequest.onBeforeRequest((details, callback) => {
          if (details && details.webContentsId !== undefined && tabsByContentsId.has(details.webContentsId)) {
            pendingRequests.set(details.id, {
              method: details.method || 'GET',
              url: details.url || '',
              resourceType: details.resourceType || '',
              startedAt: Date.now(),
              webContentsId: details.webContentsId,
              requestHeaders: {},
            });
          }
          callback({});
        });
        if (typeof previewSession.webRequest.onBeforeSendHeaders === 'function') {
          previewSession.webRequest.onBeforeSendHeaders((details, callback) => {
            const pending = details ? pendingRequests.get(details.id) : null;
            if (pending && details.requestHeaders) {
              pending.requestHeaders = normalizeHeaders(details.requestHeaders);
            }
            callback({});
          });
        }
        if (typeof previewSession.webRequest.onCompleted === 'function') {
          previewSession.webRequest.onCompleted(details => {
            const pending = pendingRequests.get(details.id);
            pendingRequests.delete(details.id);
            const targetTab = tabsByContentsId.get(details.webContentsId);
            if (!targetTab || targetTab.cdpNetworkEnabled) return;
            const responseHeaders = normalizeHeaders(details.responseHeaders);
            appendRingBuffer(targetTab.networkLogs, {
              id: nextRequestId(),
              method: details.method || pending?.method || 'GET',
              url: details.url || pending?.url || '',
              resourceType: details.resourceType || pending?.resourceType || '',
              statusCode: Number.isFinite(details.statusCode) ? details.statusCode : 0,
              ok: Number.isFinite(details.statusCode) ? details.statusCode >= 200 && details.statusCode < 400 : true,
              durationMs: pending ? Math.max(0, Date.now() - pending.startedAt) : 0,
              error: '',
              timestamp: Date.now(),
              contentType: resolveContentType(responseHeaders),
              requestHeaders: pending?.requestHeaders || {},
              responseHeaders,
              requestBody: '',
              responseBody: '',
              base64Encoded: false,
              bodyLength: 0,
              bodyCaptured: false,
              bodyUnavailableReason: 'webRequest 通道不提供响应体（CDP Network 未启用）',
              _bodyPromise: null,
            });
          });
        }
        if (typeof previewSession.webRequest.onErrorOccurred === 'function') {
          previewSession.webRequest.onErrorOccurred(details => {
            const pending = pendingRequests.get(details.id);
            pendingRequests.delete(details.id);
            const targetTab = tabsByContentsId.get(details.webContentsId);
            if (!targetTab || targetTab.cdpNetworkEnabled) return;
            appendRingBuffer(targetTab.networkLogs, {
              id: nextRequestId(),
              method: details.method || pending?.method || 'GET',
              url: details.url || pending?.url || '',
              resourceType: details.resourceType || pending?.resourceType || '',
              statusCode: 0,
              ok: false,
              durationMs: pending ? Math.max(0, Date.now() - pending.startedAt) : 0,
              error: details.error || 'net::ERR_FAILED',
              timestamp: Date.now(),
              contentType: '',
              requestHeaders: pending?.requestHeaders || {},
              responseHeaders: {},
              requestBody: '',
              responseBody: '',
              base64Encoded: false,
              bodyLength: 0,
              bodyCaptured: false,
              bodyUnavailableReason: 'webRequest 通道不提供响应体（CDP Network 未启用）',
              _bodyPromise: null,
            });
          });
        }
      }
    }
    const view = new WebContentsView({webPreferences: {
      session: previewSession, nodeIntegration: false, contextIsolation: true, sandbox: true, webSecurity: true,
      // 关掉后台节流：面板为了露出悬浮菜单/弹窗会把原生视图 setVisible(false)，
      // 默认设置下页面会被判成 hidden（visibilitychange），抖音这类站点会自行重载或暂停播放，
      // 用户看到的是「点一下按钮页面重载了」。
      backgroundThrottling: false,
    }});
    applyViewTheme(view);
    const tab = {id: randomUUID(), view, contents: view.webContents, parent: state.window, url: '', title: '', favicon: '', loadState: 'idle',
      isLoading: false, committedNavigation: false, offstage: false, errorCode: 0, errorDescription: '', timer: undefined,
      openedByAgent: Boolean(openedByAgent), ownerSessionId: typeof ownerSessionId === 'string' ? ownerSessionId.trim() : '', agentGlowDismissed: false, agentBusy: false, agentPaused: false, agentDispatching: false, agentResumeWaiters: [], agentOverlayTimer: undefined,
      cdpNetworkEnabled: false, consoleLogs: [], networkLogs: []};
    state.tabs.set(tab.id, tab);
    if (tab.contents && tab.contents.id !== undefined) {
      tabsByContentsId.set(tab.contents.id, tab);
    }
    if (!background || !state.activeTabId) state.activeTabId = tab.id;
    view.setVisible(false);
    state.window.contentView.addChildView(view);
    const contents = tab.contents;
    if (
      contents?.debugger &&
      typeof contents.debugger.attach === 'function' &&
      typeof contents.debugger.sendCommand === 'function' &&
      typeof contents.debugger.on === 'function'
    ) {
      const dbg = contents.debugger;
      const cdpPending = new Map();
      try {
        if (typeof dbg.isAttached !== 'function' || !dbg.isAttached()) {
          dbg.attach('1.3');
        }
        tab.cdpNetworkEnabled = true;
        dbg.on('detach', () => {
          tab.cdpNetworkEnabled = false;
          cdpPending.clear();
        });
        dbg.on('message', (_event, method, params) => {
          if (!params || !params.requestId) return;
          if (method === 'Network.requestWillBeSent') {
            const req = params.request || {};
            cdpPending.set(params.requestId, {
              method: req.method || 'GET',
              url: req.url || '',
              resourceType: params.type || '',
              requestHeaders: normalizeHeaders(req.headers),
              requestBody: typeof req.postData === 'string' ? req.postData.slice(0, MAX_STORED_RESPONSE_BODY_CHARS) : '',
              responseHeaders: {},
              mimeType: '',
              statusCode: 0,
              startedAt: Date.now(),
            });
          } else if (method === 'Network.responseReceived') {
            const pending = cdpPending.get(params.requestId);
            if (!pending) return;
            const res = params.response || {};
            pending.statusCode = Number.isFinite(res.status) ? res.status : 0;
            pending.responseHeaders = normalizeHeaders(res.headers);
            pending.mimeType = typeof res.mimeType === 'string' ? res.mimeType : '';
            if (res.requestHeaders) {
              pending.requestHeaders = {...pending.requestHeaders, ...normalizeHeaders(res.requestHeaders)};
            }
          } else if (method === 'Network.loadingFinished') {
            const pending = cdpPending.get(params.requestId);
            cdpPending.delete(params.requestId);
            if (!pending) return;
            const entry = {
              id: nextRequestId(),
              method: pending.method,
              url: pending.url,
              resourceType: pending.resourceType,
              statusCode: pending.statusCode,
              ok: pending.statusCode > 0 ? pending.statusCode >= 200 && pending.statusCode < 400 : true,
              durationMs: Math.max(0, Date.now() - pending.startedAt),
              error: '',
              timestamp: Date.now(),
              contentType: resolveContentType(pending.responseHeaders, pending.mimeType),
              requestHeaders: pending.requestHeaders,
              responseHeaders: pending.responseHeaders,
              requestBody: pending.requestBody,
              responseBody: '',
              base64Encoded: false,
              bodyLength: 0,
              bodyCaptured: false,
              bodyUnavailableReason: '响应体尚未抓取完成',
              _bodyPromise: null,
            };
            appendRingBuffer(tab.networkLogs, entry);
            entry._bodyPromise = dbg.sendCommand('Network.getResponseBody', {requestId: params.requestId})
              .then(res => {
                if (res && typeof res.body === 'string') {
                  entry.bodyLength = res.body.length;
                  entry.base64Encoded = Boolean(res.base64Encoded);
                  entry.responseBody = res.body.slice(0, MAX_STORED_RESPONSE_BODY_CHARS);
                  entry.bodyCaptured = true;
                  entry.bodyUnavailableReason = '';
                }
              })
              .catch(() => {
                entry.bodyCaptured = false;
                entry.bodyUnavailableReason = '响应体已不在 CDP 缓冲（Network 缓冲被裁剪或页面已导航）';
              })
              .finally(() => {
                entry._bodyPromise = null;
              });
          } else if (method === 'Network.loadingFailed') {
            const pending = cdpPending.get(params.requestId);
            cdpPending.delete(params.requestId);
            if (!pending) return;
            appendRingBuffer(tab.networkLogs, {
              id: nextRequestId(),
              method: pending.method,
              url: pending.url,
              resourceType: pending.resourceType,
              statusCode: pending.statusCode || 0,
              ok: false,
              durationMs: Math.max(0, Date.now() - pending.startedAt),
              error: params.errorText || 'net::ERR_FAILED',
              timestamp: Date.now(),
              contentType: resolveContentType(pending.responseHeaders, pending.mimeType),
              requestHeaders: pending.requestHeaders,
              responseHeaders: pending.responseHeaders,
              requestBody: pending.requestBody,
              responseBody: '',
              base64Encoded: false,
              bodyLength: 0,
              bodyCaptured: false,
              bodyUnavailableReason: '请求失败，没有响应体',
              _bodyPromise: null,
            });
          }
        });
        Promise.resolve(dbg.sendCommand('Network.enable', {
          maxTotalBufferSize: 10 * 1024 * 1024,
          maxResourceBufferSize: 5 * 1024 * 1024,
        })).catch(() => {
          tab.cdpNetworkEnabled = false;
        });
      } catch {
        tab.cdpNetworkEnabled = false;
      }
    }
    const current = () => state.tabs.get(tab.id) === tab;
    const send = () => { if (current()) { applyLayout(state); publish(state); } };
    const fail = (code, description) => {
      if (!current()) return;
      clearTimer(tab);
      tab.isLoading = false;
      tab.loadState = 'failed';
      tab.errorCode = code;
      tab.errorDescription = description;
      send();
    };
    const guardNavigation = (event, target) => {
      try { normalizeTargetUrl(target); } catch (error) { event.preventDefault(); fail(-301, error.message); }
    };
    contents.on('context-menu', (_event, params) => {
      let menuClass = Menu;
      if (!menuClass) {
        try { menuClass = require('electron').Menu; } catch { menuClass = undefined; }
      }
      if (!menuClass) return;
      const hasText = Boolean(params.selectionText && params.selectionText.trim());
      const template = [
        {
          label: hasText ? menuLabels.showWithAgentWithSelection : menuLabels.showWithAgent,
          click: async () => {
            try {
              const payload = await captureShowWithAgentPayload(tab, params.selectionText);
              if (!state.host.isDestroyed()) {
                state.host.send(CHANNELS.showWithAgent, payload);
              }
            } catch (error) {
              console.error(`页面截图失败: url=${tab.url}`, error);
            }
          },
        },
        { type: 'separator' },
        {
          label: menuLabels.back,
          enabled: !contents.isDestroyed() && contents.navigationHistory && contents.navigationHistory.canGoBack(),
          click: () => { if (contents.navigationHistory && contents.navigationHistory.canGoBack()) contents.navigationHistory.goBack(); },
        },
        {
          label: menuLabels.forward,
          enabled: !contents.isDestroyed() && contents.navigationHistory && contents.navigationHistory.canGoForward(),
          click: () => { if (contents.navigationHistory && contents.navigationHistory.canGoForward()) contents.navigationHistory.goForward(); },
        },
        {
          label: menuLabels.reload,
          enabled: Boolean(tab.url),
          click: () => contents.reload(),
        },
      ];
      const menu = menuClass.buildFromTemplate(template);
      menu.popup({ window: state.window });
    });
    contents.on('console-message', (event, legacyLevel, legacyMessage, legacyLine, legacySourceId) => {
      if (!current()) return;
      const isObjEvent = event && typeof event === 'object' && 'message' in event && legacyMessage === undefined;
      const level = normalizeConsoleLevel(isObjEvent ? event.level : legacyLevel);
      const message = String(isObjEvent ? event.message : (legacyMessage ?? '')).slice(0, 1000);
      const line = Number.isFinite(isObjEvent ? event.lineNumber : legacyLine)
        ? Number(isObjEvent ? event.lineNumber : legacyLine)
        : 0;
      const sourceId = String(isObjEvent ? (event.sourceId || '') : (legacySourceId || '')).slice(0, 300);
      appendRingBuffer(tab.consoleLogs, {level, message, line, sourceId, timestamp: Date.now()});
    });
    contents.on('will-navigate', guardNavigation);
    contents.on('will-redirect', guardNavigation);
    contents.on('content-bounds-updated', event => event.preventDefault());
    contents.on('did-start-navigation', (_event, _url, inPlace, mainFrame) => {
      if (!current() || !mainFrame || inPlace) return;
      clearTimer(tab);
      tab.committedNavigation = false;
      applyViewTheme(tab.view);
      tab.isLoading = true;
      tab.loadState = 'loading';
      tab.errorCode = 0;
      tab.errorDescription = '';
      tab.timer = setTimeout(() => {
        tab.timer = undefined;
        if (current() && tab.loadState === 'loading') { tab.loadState = 'timeout'; send(); }
      }, timeoutMs);
      send();
    });
    const updateUrl = url => {
      try { tab.url = normalizeTargetUrl(url); } catch { return; }
      send();
    };
    contents.on('did-navigate', (_event, url) => { tab.committedNavigation = true; applyViewTheme(tab.view); updateUrl(url); });
    contents.on('dom-ready', () => {
      if (!current()) return;
      applyViewTheme(tab.view);
      applyLayout(state);
      if (isAgentGlowActive(tab) || tab.agentBusy) void syncAgentOverlay(tab);
    });
    contents.on('focus', () => {
      if (current() && state.bookmarksView) {
        destroyBookmarksOverlay(state);
        sendBookmarksAction(state, 'close');
      }
    });
    contents.on('did-navigate-in-page', (_event, url, mainFrame) => { if (mainFrame) updateUrl(url); });
    contents.on('page-title-updated', (_event, title) => { tab.title = title; send(); });
    contents.on('page-favicon-updated', (_event, favicons) => {
      tab.favicon = favicons.find(url => { try { normalizeTargetUrl(url); return true; } catch { return false; } }) ?? '';
      send();
    });
    contents.on('did-finish-load', () => {
      // 旧错误页的完成事件可能迟到，不能结束尚未提交的新导航。
      if (!current() || !tab.committedNavigation || contents.getURL() !== tab.url) return;
      clearTimer(tab);
      tab.isLoading = false;
      if (tab.loadState !== 'failed') tab.loadState = 'loaded';
      send();
    });
    contents.on('did-stop-loading', () => {
      if (!current() || contents.isLoadingMainFrame()) return;
      tab.isLoading = false;
      if (tab.loadState === 'loading') { clearTimer(tab); tab.loadState = 'stopped'; }
      send();
    });
    contents.on('did-fail-load', (_event, code, description, _url, mainFrame) => { if (mainFrame && code !== -3) fail(code, description); });
    contents.on('render-process-gone', (_event, details) => fail(0, `网页进程已退出: reason=${details.reason}`));
    contents.setWindowOpenHandler(details => {
      if (!current()) return {action: 'deny'};
      try {
        const url = normalizeTargetUrl(details.url);
        const post = details.postBody;
        const options = {httpReferrer: details.referrer};
        if (post) {
          options.postData = post.data;
          options.extraHeaders = `Content-Type: ${post.contentType}${post.boundary ? '; boundary=' + post.boundary : ''}`;
        }
        createTab(state, {url, background: details.disposition === 'background-tab', options});
        applyLayout(state);
        publish(state);
      } catch (error) { fail(-301, error.message); }
      return {action: 'deny'};
    });
    if (url) load(state, tab, url, options);
    return tab;
  };

  /**
   * 打开一个网页时该落在哪个标签：复用判定在 {@link ../../browser-open-target.cjs}，
   * 与 MCP 的 {@code browser_navigate} 共用同一份规则；本文件只负责把 Electron 的 createTab 注进去。
   */
  const resolveOpenTarget = (state, url) => resolveOpenTargetWith(state, url, tabState => createTab(tabState));

  const command = (state, request) => {
    switch (request.action) {
      case 'sync': if (!state.tabs.size) createTab(state); break;
      case 'create': {
        const url = request.url === undefined ? undefined : normalizeTargetUrl(request.url);
        createTab(state, {url}); break;
      }
      case 'activate': state.activeTabId = requireTab(state, request.tabId).id; break;
      case 'close-tab': {
        const tab = requireTab(state, request.tabId);
        const ids = [...state.tabs.keys()];
        const index = ids.indexOf(tab.id);
        destroyTab(state, tab);
        if (state.activeTabId === tab.id) state.activeTabId = ids[index + 1] ?? ids[index - 1] ?? '';
        if (!state.tabs.size) createTab(state);
        break;
      }
      case 'navigate': {
        const url = normalizeTargetUrl(request.url);
        // 带 tabId ＝「就在这个标签里跳」（地址栏回车、预览面板指名的标签）；
        // 不带 ＝「打开一个网页」（书签），交给 resolveOpenTarget 决定复用还是新开。
        const tab = request.tabId ? requireTab(state, request.tabId) : resolveOpenTarget(state, url);
        // 「打开一个网页」（书签/外部入口）命中当前这页、且上次是正常加载完的：只激活，不再 loadURL，
        // 否则点一下当前页的书签就把用户正在看的页面整个刷掉（抖音这类站点还会顺势超时）。
        // 地址栏回车（带 tabId）仍按浏览器习惯原地重载，那是用户明确要求的。
        const alreadyThere = !request.tabId && tab.url === url && tab.loadState === 'loaded';
        if (!alreadyThere) load(state, tab, url);
        break;
      }
      case 'back': case 'forward': case 'reload': case 'stop': {
        const tab = requireTab(state, request.tabId);
        const contents = tab.contents;
        if (request.action === 'back' && contents.navigationHistory.canGoBack()) contents.navigationHistory.goBack();
        if (request.action === 'forward' && contents.navigationHistory.canGoForward()) contents.navigationHistory.goForward();
        if (request.action === 'reload' && tab.url) contents.reload();
        if (request.action === 'stop') { clearTimer(tab); contents.stop(); tab.isLoading = false; tab.loadState = 'stopped'; }
        break;
      }
      case 'show-with-agent': {
        const tab = request.tabId ? requireTab(state, request.tabId) : (state.tabs.get(state.activeTabId) ?? requireTab(state, ''));
        return captureShowWithAgentPayload(tab, request.selectionText).then(payload => {
          if (!state.host.isDestroyed()) {
            state.host.send(CHANNELS.showWithAgent, payload);
          }
          return payload;
        });
      }
      case 'dismiss-agent-glow': {
        const tab = request.tabId ? requireTab(state, request.tabId) : (state.tabs.get(state.activeTabId) ?? requireTab(state, ''));
        tab.agentGlowDismissed = true;
        void syncAgentOverlay(tab);
        break;
      }
      case 'pause-agent': {
        const tab = request.tabId ? requireTab(state, request.tabId) : (state.tabs.get(state.activeTabId) ?? requireTab(state, ''));
        tab.agentPaused = true;
        void syncAgentOverlay(tab, {forceHide: true});
        break;
      }
      case 'resume-agent': {
        const tab = request.tabId ? requireTab(state, request.tabId) : (state.tabs.get(state.activeTabId) ?? requireTab(state, ''));
        tab.agentPaused = false;
        if (Array.isArray(tab.agentResumeWaiters) && tab.agentResumeWaiters.length > 0) {
          const waiters = tab.agentResumeWaiters.splice(0, tab.agentResumeWaiters.length);
          for (const waiter of waiters) waiter.resolve();
        }
        void syncAgentOverlay(tab);
        break;
      }
      case 'open-bookmarks': {
        openBookmarksOverlay(state, request);
        return {opened: true};
      }
      case 'close-bookmarks': {
        destroyBookmarksOverlay(state);
        return {closed: true};
      }
      case 'close': destroyTabs(state); state.closed = true; state.layout = null; break;
      default: throw new Error('不支持此网页标签操作');
    }
    applyLayout(state);
    return publish(state);
  };
  const handle = (channel, action) => ipcMain.handle(channel, (event, request) => {
    try {
      const window = assertSender(event);
      const generation = normalizeGeneration(request?.generation);
      const state = getState(window);
      if (generation < state.generation || (state.closed && generation <= state.generation)) throw new Error('页面预览请求已过期');
      if (generation > state.generation) {
        destroyTabs(state); state.generation = generation; state.revision = 0; state.closed = false; state.layout = null;
      }
      const data = action(state, request);
      if (data && typeof data.then === 'function') {
        return data.then(resolved => ({ok: true, data: resolved})).catch(error => ({ok: false, error: error.message}));
      }
      return {ok: true, data};
    } catch (error) { return {ok: false, error: error.message}; }
  });
  handle(CHANNELS.command, command);
  handle(CHANNELS.layout, (state, request) => {
    state.layout = normalizeLayout(request);
    applyLayout(state);
    return {applied: true};
  });
  ipcMain.handle(CHANNELS.labels, (event, request) => {
    try {
      assertSender(event);
      menuLabels = normalizeMenuLabels(request);
      return {ok: true, data: {applied: true}};
    } catch (error) { return {ok: false, error: error.message}; }
  });
  const setTheme = isDark => {
    darkTheme = Boolean(isDark);
    for (const state of states.values()) {
      for (const tab of state.tabs.values()) applyViewTheme(tab.view);
    }
  };

  /**
   * 取自动化用的标签状态，必要时在幕后把标签建起来。
   *
   * <p>用户收起预览面板后 agent 仍要用浏览器，所以这里**不主动把面板弹出来**：
   * 只有浏览器在本代还没露过面（{@code generation} 仍为 0）时才请渲染层展开一次，
   * 且每个状态只请一次——渲染层没响应时不再反复打扰。</p>
   *
   * <p>绝不能等 {@code layout.visible}：面板收起时它永远是 false，等满超时就变成
   * 每次工具调用白等 2 秒。可见性由渲染层按自己的布局决定，这里只保证标签活着。</p>
   */
  const ensureAutomationState = async () => {
    const window = getWindow();
    if (!window || window.isDestroyed()) {
      throw new Error('主窗口未就绪或已关闭');
    }
    const state = getState(window);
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
    if (!state.tabs.size) createTab(state);
    applyLayout(state);
    return state;
  };

  const normalizeSessionId = value => {
    if (typeof value === 'string') return value.trim();
    if (typeof value === 'number' && Number.isFinite(value)) return String(value);
    return '';
  };

  const assertTabSession = (tab, sessionId) => {
    if (!tab) return;
    if (tab.ownerSessionId && !sessionId) {
      throw new Error(`会话隔离拒绝：标签页 ${tab.id} 已绑定会话 ${tab.ownerSessionId}，调用必须携带一致的 sessionId`);
    }
    if (tab.ownerSessionId && sessionId && tab.ownerSessionId !== sessionId) {
      throw new Error(`会话隔离拒绝：标签页 ${tab.id} 属于会话 ${tab.ownerSessionId}，当前会话 ${sessionId} 无权操作`);
    }
  };

  const resolveAutomationTab = (state, tabId, sessionId = '') => {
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
      return createTab(state, {ownerSessionId: sessionId, openedByAgent: true});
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
    return createTab(state);
  };

  const waitForTabLoad = (tab, waitMs) => new Promise(resolve => {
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

  const waitUntilAgentResumed = tab => {
    if (!tab.agentPaused) return Promise.resolve();
    return new Promise((resolve, reject) => {
      if (!Array.isArray(tab.agentResumeWaiters)) tab.agentResumeWaiters = [];
      tab.agentResumeWaiters.push({resolve, reject});
    });
  };

  const withAgentControl = async (tab, fn) => {
    await waitUntilAgentResumed(tab);
    beginAgentControl(tab);
    tab.agentDispatching = true;
    await syncAgentOverlay(tab);
    try {
      return await fn();
    } finally {
      tab.agentDispatching = false;
      endAgentControl(tab);
    }
  };

  /** 工具宿主：把标签、脚本、截图能力交给 electron/mcp/tools 下的工具实现。 */
  const host = {
    designBridge,
    defaultInteractiveSelector: DEFAULT_INTERACTIVE_SELECTOR,
    defaultClickSelector: DEFAULT_CLICK_SELECTOR,
    acquireState: () => ensureAutomationState(),
    resolveTab: (state, tabId) => resolveAutomationTab(state, tabId),
    requireTab,
    createTab: state => createTab(state),
    /** 打开网页的落点判定（空白 → 同址 → 新开）：与 command.navigate 共用同一份规则。 */
    resolveOpenTarget: (state, url) => resolveOpenTarget(state, url),
    publish,
    listTabs: async () => snapshot(await ensureAutomationState()),
    activateTab: (state, tab) => {
      state.activeTabId = tab.id;
      applyLayout(state);
      return publish(state);
    },
    closeTab: (state, tab) => {
      const ids = [...state.tabs.keys()];
      const index = ids.indexOf(tab.id);
      destroyTab(state, tab);
      if (state.activeTabId === tab.id) state.activeTabId = ids[index + 1] ?? ids[index - 1] ?? '';
      if (!state.tabs.size) createTab(state);
      applyLayout(state);
      return publish(state);
    },
    loadUrl: (state, tab, url) => {
      load(state, tab, url);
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
    waitForTabLoad: (tab, waitMs) => waitForTabLoad(tab, waitMs),
    withAgentControl,
    runScript: (tab, name, args) => runPageScript(tab.contents, name, args),
    sleep: ms => new Promise(resolve => setTimeout(resolve, ms)),
    logs: tab => ({
      console: Array.isArray(tab.consoleLogs) ? tab.consoleLogs : [],
      network: Array.isArray(tab.networkLogs) ? tab.networkLogs : [],
    }),
    getPanelViewport: tab => {
      const bounds = typeof tab?.view?.getBounds === 'function' ? tab.view.getBounds() : null;
      return bounds && bounds.width > 0 && bounds.height > 0 ? {width: bounds.width, height: bounds.height} : null;
    },
    readActiveElement: async tab => {
      const contents = tab?.contents;
      const currentUrl = tab?.url || (typeof contents?.getURL === 'function' ? contents.getURL() : '');
      if (!currentUrl || !contents || contents.isDestroyed() || typeof contents.executeJavaScript !== 'function') {
        return null;
      }
      try {
        return await Promise.race([
          contents.executeJavaScript(`(() => {
            const el = document.activeElement;
            if (!el) return null;
            const tag = el.tagName || '';
            const isEditable = tag === 'INPUT' || tag === 'TEXTAREA' || Boolean(el.isContentEditable);
            const valueLength = typeof el.value === 'string' ? el.value.length : (el.isContentEditable ? (el.textContent || '').length : undefined);
            return {tag, id: el.id || '', isEditable, ...(valueLength !== undefined ? {valueLength} : {})};
          })()`, true),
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
    /** 原生输入只在视图真的显示给用户时才可靠：幕后（面板收起）Chromium 会吞掉键盘事件。 */
    isViewVisible: tab => Boolean(tab?.view?.getVisible?.()) && !tab?.offstage,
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
    /** 派发坐标鼠标事件（点击/双击/右键/拖拽）：面板可见时优先原生 sendInputEvent，折叠/幕后时走 CDP。 */
    dispatchMouse: async (tab, {x, y, button = 'left', clickCount = 1, hoverOnly = false, dragTo = null} = {}) => {
      const targetX = Math.round(x);
      const targetY = Math.round(y);
      const count = Math.max(1, Math.min(3, Math.round(clickCount || 1)));
      const viewVisible = Boolean(tab?.view?.getVisible?.()) && !tab?.offstage;
      if (viewVisible && typeof tab?.contents?.sendInputEvent === 'function') {
        tab.contents.focus?.();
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
    },
    /**
     * 观察一次动作是否引发导航。
     *
     * <p>必须在动作**之前**注册监听、动作**之后**调用 settle：否则导航起头早于计时器，
     * 静默窗口会误判成「没导航」。</p>
     */
    beginNavigationWatch: tab => {
      const contents = tab.contents;
      if (!contents || contents.isDestroyed() || typeof contents.on !== 'function') {
        return {settle: async () => null};
      }
      let sawStart = false;
      const onStart = (_event, _url, _inPlace, mainFrame) => {
        if (mainFrame) sawStart = true;
      };
      contents.on('did-start-navigation', onStart);
      return {
        settle: ({silenceMs = 400, maxWaitMs = 5000} = {}) => new Promise(resolve => {
          let settled = false;
          let silenceTimer = null;
          let hardTimer = null;
          const onStop = () => {
            if (sawStart) finish();
          };
          const finish = () => {
            if (settled) return;
            settled = true;
            clearTimeout(silenceTimer);
            clearTimeout(hardTimer);
            contents.removeListener('did-start-navigation', onStart);
            contents.removeListener('did-stop-loading', onStop);
            resolve({url: tab.url, title: tab.title, loadState: tab.loadState, navigated: sawStart});
          };
          contents.on('did-stop-loading', onStop);
          // 动作后这段时间内没有任何主框架导航起头，就判定为「不导航」
          silenceTimer = setTimeout(() => {
            if (!sawStart) finish();
          }, silenceMs);
          hardTimer = setTimeout(finish, maxWaitMs);
        }),
      };
    },
    captureScreenshot: async (tab, {maxWidth, viewportWidth, viewportHeight, fullPage}) => {
      const contents = tab.contents;
      if (!contents || contents.isDestroyed()) throw new Error('网页实例不可用');
      // 幕后（面板收起）时视图在屏幕外的宿主窗口里，没有合成帧可等，rAF 不会来。
      const offstage = Boolean(tab.offstage);
      const settleFrame = async () => {
        if (offstage) {
          await new Promise(resolve => setTimeout(resolve, 80));
          return;
        }
        await runPageScript(contents, 'raf-wait').catch(() => undefined);
      };
      await syncAgentOverlay(tab, {forceHide: true, waitForPaint: !offstage});
      const captureWidth = viewportWidth > 0 ? viewportWidth : HIDDEN_VIEW_SIZE.width;
      const captureHeight = viewportWidth > 0 ? viewportHeight : HIDDEN_VIEW_SIZE.height;
      const needsOverride = viewportWidth > 0;
      try {
        let pngBuffer = null;
        let finalSize = null;
        const canUseCdp = (needsOverride || fullPage || offstage)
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
                return await dbg.sendCommand(
                  'Page.captureScreenshot',
                  fullPage ? {format: 'png', captureBeyondViewport: true} : {format: 'png'},
                );
              } finally {
                if (metricsOverridden) {
                  await dbg.sendCommand('Emulation.clearDeviceMetricsOverride').catch(() => undefined);
                }
              }
            });
            if (cdpResult && typeof cdpResult.data === 'string' && cdpResult.data) {
              pngBuffer = Buffer.from(cdpResult.data, 'base64');
              if (nativeImage && typeof nativeImage.createFromBuffer === 'function') {
                let image = nativeImage.createFromBuffer(pngBuffer);
                let size = image.getSize();
                if (Number.isFinite(maxWidth) && maxWidth > 0 && size.width > maxWidth) {
                  image = image.resize({width: Math.round(maxWidth)});
                  size = image.getSize();
                  pngBuffer = image.toPNG();
                }
                if (size.width > 0 && size.height > 0) finalSize = size;
              }
              if (!finalSize) {
                finalSize = readPngDimensions(pngBuffer) || {
                  width: captureWidth || DEFAULT_SCREENSHOT_VIEWPORT.width,
                  height: captureHeight,
                };
              }
            }
          } catch {
            // CDP 截图失败（如被外部 DevTools 占用）时回退到原生 capturePage
            pngBuffer = null;
            finalSize = null;
          }
        }
        if (!pngBuffer) {
          let image = await contents.capturePage();
          const size = image.getSize();
          if (Number.isFinite(maxWidth) && maxWidth > 0 && size.width > maxWidth) {
            image = image.resize({width: Math.round(maxWidth)});
          }
          finalSize = image.getSize();
          pngBuffer = image.toPNG();
        }
        return {buffer: pngBuffer, width: finalSize.width, height: finalSize.height};
      } finally {
        await syncAgentOverlay(tab);
      }
    },
    saveScreenshot: async (buffer, savePath) => {
      if (savePath) {
        if (!path.isAbsolute(savePath)) throw new Error('savePath 必须是绝对路径');
        const target = path.normalize(savePath);
        await fs.promises.mkdir(path.dirname(target), {recursive: true});
        await fs.promises.writeFile(target, buffer);
        return target;
      }
      const dir = process.platform === 'win32' && process.env.PUBLIC
        ? path.join(process.env.PUBLIC, 'lingxi-browser-mcp')
        : path.join(os.tmpdir(), 'lingxi-browser-mcp');
      await fs.promises.mkdir(dir, {recursive: true});
      const filePath = path.join(dir, `shot-${Date.now()}-${randomUUID().slice(0, 8)}.png`);
      await fs.promises.writeFile(filePath, buffer);
      return filePath;
    },
  };

  const createScopedHost = (sessionId = '') => ({
    ...host,
    resolveTab: (state, tabId) => resolveAutomationTab(state, tabId, sessionId),
    requireTab: (state, tabId) => {
      const target = requireTab(state, tabId);
      assertTabSession(target, sessionId);
      return target;
    },
    createTab: (state, opts = {}) => createTab(state, {
      ...opts,
      ownerSessionId: sessionId || opts.ownerSessionId || '',
      openedByAgent: Boolean(sessionId || opts.openedByAgent),
    }),
    resolveOpenTarget: (state, url) => {
      if (!sessionId) return resolveOpenTarget(state, url);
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
      return createTab(state, {ownerSessionId: sessionId, openedByAgent: true});
    },
    listTabs: async () => {
      const snap = snapshot(await ensureAutomationState());
      if (!sessionId) return snap;
      return {...snap, tabs: snap.tabs.filter(item => !item.ownerSessionId || item.ownerSessionId === sessionId)};
    },
    withAgentControl: async (tab, fn) => {
      assertTabSession(tab, sessionId);
      return withAgentControl(tab, fn);
    },
  });

  const automation = {};
  for (const tool of listTools(false)) {
    if (!tool.method) continue;
    automation[tool.method] = (args = {}) => tool.run(createScopedHost(normalizeSessionId(args?.sessionId)), args);
  }
  const tabsTool = listTools(false).find(tool => tool.name === 'browser_tabs');
  automation.listTabs = (args = {}) => tabsTool.run(createScopedHost(normalizeSessionId(args?.sessionId)), {action: 'list'});
  automation.activateTab = args => {
    const parsed = typeof args === 'string' ? {tabId: args} : (args || {});
    return tabsTool.run(createScopedHost(normalizeSessionId(parsed.sessionId)), {action: 'activate', tabId: parsed.tabId});
  };
  automation.closeTab = args => {
    const parsed = typeof args === 'string' ? {tabId: args} : (args || {});
    return tabsTool.run(createScopedHost(normalizeSessionId(parsed.sessionId)), {action: 'close', tabId: parsed.tabId});
  };

  return {
    setTheme,
    automation,
    close: () => {
      for (const state of [...states.values()]) release(state);
      if (offstageHost && !offstageHost.isDestroyed()) offstageHost.destroy();
      offstageHost = null;
      ipcMain.removeHandler(CHANNELS.command);
      ipcMain.removeHandler(CHANNELS.layout);
      ipcMain.removeHandler(CHANNELS.labels);
    },
  };
}
module.exports = {registerProjectPagePreview, normalizeTargetUrl, normalizeTargetOrigin, normalizeGeneration, normalizeLayout, normalizeMenuLabels, DEFAULT_MENU_LABELS, DEFAULT_INTERACTIVE_SELECTOR, DEFAULT_CLICK_SELECTOR, buildQueryScript, CHANNELS, PROJECT_PAGE_LOAD_TIMEOUT_MS, VIEW_BG_COLORS};
