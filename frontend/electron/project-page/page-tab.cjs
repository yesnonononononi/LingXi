/**
 * 网页标签的生命周期：创建、导航、事件绑定、销毁，以及「打开一个网页」的落点判定。
 *
 * <p>标签内的网页实例是本模块唯一持有原生视图的地方；视图摆放交给 view-layout，
 * 状态投影交给 preview-context，这里只维护标签自身的状态机。</p>
 */

const {randomUUID} = require('node:crypto');
const {CHANNELS, normalizeTargetUrl, isAgentShieldActive} = require('./contract.cjs');
const {publish} = require('./preview-context.cjs');
const {applyLayout, applyViewTheme} = require('./view-layout.cjs');
const {ensurePreviewSession, detachCdpNetworkTap} = require('./network-tap.cjs');
const {destroyBookmarksOverlay, sendBookmarksAction} = require('./bookmarks-overlay.cjs');
const {resolveOpenTarget: resolveOpenTargetWith} = require('../browser-open-target.cjs');
const {normalizeConsoleLevel, appendRingBuffer} = require('../mcp/logs.cjs');

function clearTimer(tab) {
  clearTimeout(tab.timer);
  tab.timer = undefined;
}

/** 销毁单个标签：取消等待者、摘视图、关网页实例。 */
function destroyTab(ctx, state, tab) {
  state.tabs.delete(tab.id);
  if (state.fullscreenTabId === tab.id) state.fullscreenTabId = '';
  if (tab.contents && tab.contents.id !== undefined) {
    ctx.tabsByContentsId.delete(tab.contents.id);
  }
  if (Array.isArray(tab.agentResumeWaiters) && tab.agentResumeWaiters.length > 0) {
    for (const waiter of tab.agentResumeWaiters) {
      waiter.reject(new Error('网页标签已关闭，人工接管等待已取消'));
    }
    tab.agentResumeWaiters = [];
  }
  clearTimer(tab);
  clearTimeout(tab.agentOverlayTimer);
  tab.agentOverlayTimer = undefined;
  // 视图可能正挂在幕后宿主窗口里：从它真正的父容器上摘，别写死主窗口
  const parent = tab.parent ?? state.window;
  if (parent && typeof parent.isDestroyed === 'function' && !parent.isDestroyed()) {
    parent.contentView.removeChildView(tab.view);
  }
  if (!tab.contents.isDestroyed()) {
    detachCdpNetworkTap(tab);
    tab.contents.close({waitForBeforeUnload: false});
  }
}

/** 销毁该会话的全部标签与浮层。 */
function destroyTabs(ctx, state) {
  destroyBookmarksOverlay(state);
  for (const tab of [...state.tabs.values()]) destroyTab(ctx, state, tab);
  state.activeTabId = '';
  state.fullscreenTabId = '';
}

/** 释放整个会话状态（主窗口销毁或主框架整体导航时）。 */
function release(ctx, state) {
  destroyTabs(ctx, state);
  state.host.removeListener('destroyed', state.release);
  state.host.removeListener('did-start-navigation', state.hostNavigation);
  if (state.window && typeof state.window.removeListener === 'function') {
    state.window.removeListener('resize', state.windowFullscreenSync);
    state.window.removeListener('enter-full-screen', state.windowFullscreenSync);
    state.window.removeListener('leave-full-screen', state.windowLeaveFullscreen);
  }
  ctx.states.delete(state.key);
}

/** 取（或惰性建立）主窗口对应的预览会话状态。 */
function getState(ctx, window) {
  let state = ctx.states.get(window.webContents.id);
  if (!state) {
    const host = window.webContents;
    state = {key: host.id, window, host, generation: 0, revision: 0, closed: true, ensureOpenSent: false, tabs: new Map(), activeTabId: '', fullscreenTabId: '', layout: null};
    state.release = () => release(ctx, state);
    state.hostNavigation = (_event, _url, inPlace, mainFrame) => { if (mainFrame && !inPlace) release(ctx, state); };
    state.windowFullscreenSync = () => { if (state.fullscreenTabId) applyLayout(ctx, state); };
    state.windowLeaveFullscreen = () => {
      if (!state.fullscreenTabId) return;
      state.fullscreenTabId = '';
      applyLayout(ctx, state);
    };
    host.once('destroyed', state.release);
    host.on('did-start-navigation', state.hostNavigation);
    if (typeof window.on === 'function') {
      window.on('resize', state.windowFullscreenSync);
      window.on('enter-full-screen', state.windowFullscreenSync);
      window.on('leave-full-screen', state.windowLeaveFullscreen);
    }
    ctx.states.set(host.id, state);
  }
  return state;
}

function requireTab(state, id) {
  const tab = state.tabs.get(id);
  if (!tab) throw new Error('网页标签已关闭，请重新打开');
  return tab;
}

async function capturePageHtml(contents) {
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
}

/** 「让 Agent 分析此页面」的载荷：截图 + 正文快照 + 选中文本。 */
async function captureShowWithAgentPayload(tab, selectionText) {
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
}

/** 在既有标签里导航：先落定非零视口与可见性，再发起导航。 */
function load(ctx, state, tab, url, options) {
  tab.url = normalizeTargetUrl(url);
  tab.committedNavigation = false;
  applyViewTheme(ctx, tab.view);
  // 否则隐藏态的新视图会让页面首屏脚本读到 0x0 视口。
  applyLayout(ctx, state);
  // 加载失败以原生事件为准，取消旧导航产生的 Promise 拒绝不能污染新页面。
  void tab.contents.loadURL(tab.url, options).catch(() => undefined);
}

/**
 * 新建标签并绑定全部事件。
 *
 * @param ctx 共享上下文
 * @param state 会话状态
 * @param url 初始地址（可空：空白页）
 * @param background 后台打开（不抢占激活位）
 * @param options loadURL 附加选项（referrer / postData）
 * @param ownerSessionId 归属会话，用于 agent 会话隔离
 * @param openedByAgent 是否由 Agent 打开（决定光晕）
 */
function createTab(ctx, state, {url, background = false, options, ownerSessionId = '', openedByAgent = false} = {}) {
  const previewSession = ensurePreviewSession(ctx);
  const view = new ctx.deps.WebContentsView({webPreferences: {
    session: previewSession, nodeIntegration: false, contextIsolation: true, sandbox: true, webSecurity: true,
    // 关掉后台节流：面板为了露出悬浮菜单/弹窗会把原生视图 setVisible(false)，
    // 默认设置下页面会被判成 hidden（visibilitychange），抖音这类站点会自行重载或暂停播放，
    // 用户看到的是「点一下按钮页面重载了」。
    backgroundThrottling: false,
  }});
  applyViewTheme(ctx, view);
  const tab = {id: randomUUID(), view, contents: view.webContents, parent: state.window, url: '', title: '', favicon: '', loadState: 'idle',
    isLoading: false, committedNavigation: false, offstage: false, errorCode: 0, errorDescription: '', timer: undefined,
    openedByAgent: Boolean(openedByAgent), ownerSessionId: typeof ownerSessionId === 'string' ? ownerSessionId.trim() : '', agentGlowDismissed: false, agentBusy: false, agentPaused: false, agentDispatching: false, agentResumeWaiters: [], agentOverlayTimer: undefined,
    cdpNetworkEnabled: false, consoleLogs: [], networkLogs: []};
  state.tabs.set(tab.id, tab);
  if (tab.contents && tab.contents.id !== undefined) {
    ctx.tabsByContentsId.set(tab.contents.id, tab);
  }
  if (!background || !state.activeTabId) state.activeTabId = tab.id;
  view.setVisible(false);
  state.window.contentView.addChildView(view);
  const contents = tab.contents;
  const current = () => state.tabs.get(tab.id) === tab;
  const send = () => { if (current()) { applyLayout(ctx, state); publish(state); } };
  // 延迟发生的状态变化（如 Agent 接管结束后清忙碌态）由其他模块改 tab 字段，
  // 没有导航事件顺带发布，必须自己把状态推给渲染层，否则工具栏会一直停在锁死状态。
  tab.notifyState = send;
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
    let menuClass = ctx.deps.Menu;
    if (!menuClass) {
      try { menuClass = require('electron').Menu; } catch { menuClass = undefined; }
    }
    if (!menuClass) return;
    const hasText = Boolean(params.selectionText && params.selectionText.trim());
    const template = [
      {
        label: hasText ? ctx.menuLabels.showWithAgentWithSelection : ctx.menuLabels.showWithAgent,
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
        label: ctx.menuLabels.back,
        enabled: !contents.isDestroyed() && contents.navigationHistory && contents.navigationHistory.canGoBack(),
        click: () => { if (contents.navigationHistory && contents.navigationHistory.canGoBack()) contents.navigationHistory.goBack(); },
      },
      {
        label: ctx.menuLabels.forward,
        enabled: !contents.isDestroyed() && contents.navigationHistory && contents.navigationHistory.canGoForward(),
        click: () => { if (contents.navigationHistory && contents.navigationHistory.canGoForward()) contents.navigationHistory.goForward(); },
      },
      {
        label: ctx.menuLabels.reload,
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
  // 主进程侧输入屏蔽：Agent 接管期间直接拦截真实键鼠事件，不向目标页注入遮罩或全局守卫
  const guardUserInput = event => {
    if (isAgentShieldActive(tab)) event.preventDefault();
  };
  contents.on('before-input-event', guardUserInput);
  contents.on('before-mouse-event', guardUserInput);
  contents.on('did-start-navigation', (_event, _url, inPlace, mainFrame) => {
    if (!current() || !mainFrame || inPlace) return;
    clearTimer(tab);
    tab.committedNavigation = false;
    applyViewTheme(ctx, tab.view);
    tab.isLoading = true;
    tab.loadState = 'loading';
    tab.errorCode = 0;
    tab.errorDescription = '';
    tab.timer = setTimeout(() => {
      tab.timer = undefined;
      if (current() && tab.loadState === 'loading') { tab.loadState = 'timeout'; send(); }
    }, ctx.deps.timeoutMs);
    send();
  });
  const updateUrl = url => {
    try { tab.url = normalizeTargetUrl(url); } catch { return; }
    send();
  };
  contents.on('did-navigate', (_event, url) => { tab.committedNavigation = true; applyViewTheme(ctx, tab.view); updateUrl(url); });
  contents.on('dom-ready', () => {
    if (!current()) return;
    applyViewTheme(ctx, tab.view);
    applyLayout(ctx, state);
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
  contents.on('enter-html-full-screen', () => {
    if (!current()) return;
    state.fullscreenTabId = tab.id;
    if (state.activeTabId !== tab.id) {
      state.activeTabId = tab.id;
      send();
    } else {
      applyLayout(ctx, state);
    }
  });
  contents.on('leave-html-full-screen', () => {
    if (!current() || state.fullscreenTabId !== tab.id) return;
    state.fullscreenTabId = '';
    applyLayout(ctx, state);
  });
  contents.on('did-fail-load', (_event, code, description, _url, mainFrame) => { if (mainFrame && code !== -3) fail(code, description); });
  contents.on('render-process-gone', (_event, details) => {
    if (state.fullscreenTabId === tab.id) state.fullscreenTabId = '';
    fail(0, `网页进程已退出: reason=${details.reason}`);
  });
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
      const openedTab = createTab(ctx, state, {
        url,
        background: details.disposition === 'background-tab',
        options,
        ownerSessionId: tab.ownerSessionId,
        openedByAgent: tab.openedByAgent,
      });
      applyLayout(ctx, state);
      publish(state);
      if (typeof tab.onChildTabOpened === 'function') {
        tab.onChildTabOpened(openedTab);
      }
    } catch (error) { fail(-301, error.message); }
    return {action: 'deny'};
  });
  if (url) load(ctx, state, tab, url, options);
  return tab;
}

/**
 * 打开一个网页时该落在哪个标签。
 *
 * <p>复用判定在 browser-open-target.cjs，与 MCP 的 browser_navigate 共用同一份规则；
 * 本文件只负责把 createTab 注进去。</p>
 */
function resolveOpenTarget(ctx, state, url) {
  return resolveOpenTargetWith(state, url, tabState => createTab(ctx, tabState));
}

module.exports = {
  clearTimer,
  destroyTab,
  destroyTabs,
  release,
  getState,
  requireTab,
  capturePageHtml,
  captureShowWithAgentPayload,
  load,
  createTab,
  resolveOpenTarget,
};
