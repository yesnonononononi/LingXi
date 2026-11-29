/**
 * 渲染层命令通道：地址栏、标签条、书签浮层与接管按钮都从这里进主进程。
 *
 * <p>每条命令都先校验来源（必须是主窗口主框架）、再校验代号（旧代请求直接拒绝），
 * 之后才动标签。返回值统一包成 {@code {ok, data}} / {@code {ok:false, error}}，
 * 让渲染层永远有回执可判定，而不是靠超时猜。</p>
 */

const {CHANNELS, normalizeGeneration, normalizeLayout, normalizeMenuLabels} = require('./contract.cjs');
const {publish} = require('./preview-context.cjs');
const {applyLayout, applyTheme} = require('./view-layout.cjs');
const {syncAgentOverlay} = require('./agent-overlay.cjs');
const {
  destroyTab,
  destroyTabs,
  release,
  getState,
  requireTab,
  captureShowWithAgentPayload,
  load,
  createTab,
  clearTimer,
  resolveOpenTarget,
} = require('./page-tab.cjs');
const {openBookmarksOverlay, destroyBookmarksOverlay} = require('./bookmarks-overlay.cjs');
const {normalizeTargetUrl} = require('./contract.cjs');

/** 取当前激活标签；没有激活位时按 requireTab 的规则报错。 */
function activeOrRequire(state, tabId) {
  return tabId ? requireTab(state, tabId) : (state.tabs.get(state.activeTabId) ?? requireTab(state, ''));
}

function createCommand(ctx) {
  return (state, request) => {
    switch (request.action) {
      case 'sync': if (!state.tabs.size) createTab(ctx, state); break;
      case 'create': {
        const url = request.url === undefined ? undefined : normalizeTargetUrl(request.url);
        createTab(ctx, state, {url}); break;
      }
      case 'activate': state.activeTabId = requireTab(state, request.tabId).id; break;
      case 'close-tab': {
        const tab = requireTab(state, request.tabId);
        const ids = [...state.tabs.keys()];
        const index = ids.indexOf(tab.id);
        destroyTab(ctx, state, tab);
        if (state.activeTabId === tab.id) state.activeTabId = ids[index + 1] ?? ids[index - 1] ?? '';
        if (!state.tabs.size) createTab(ctx, state);
        break;
      }
      case 'navigate': {
        const url = normalizeTargetUrl(request.url);
        // 带 tabId ＝「就在这个标签里跳」（地址栏回车、预览面板指名的标签）；
        // 不带 ＝「打开一个网页」（书签），交给 resolveOpenTarget 决定复用还是新开。
        const tab = request.tabId ? requireTab(state, request.tabId) : resolveOpenTarget(ctx, state, url);
        // 「打开一个网页」命中当前这页、且上次是正常加载完的：只激活，不再 loadURL，
        // 地址栏回车（带 tabId）仍按浏览器习惯原地重载，那是用户明确要求的。
        const alreadyThere = !request.tabId && tab.url === url && tab.loadState === 'loaded';
        if (!alreadyThere) load(ctx, state, tab, url);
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
        const tab = activeOrRequire(state, request.tabId);
        return captureShowWithAgentPayload(tab, request.selectionText).then(payload => {
          if (!state.host.isDestroyed()) {
            state.host.send(CHANNELS.showWithAgent, payload);
          }
          return payload;
        });
      }
      case 'dismiss-agent-glow': {
        const tab = activeOrRequire(state, request.tabId);
        tab.agentGlowDismissed = true;
        void syncAgentOverlay(tab);
        break;
      }
      case 'pause-agent': {
        const tab = activeOrRequire(state, request.tabId);
        tab.agentPaused = true;
        void syncAgentOverlay(tab, {forceHide: true});
        break;
      }
      case 'resume-agent': {
        const tab = activeOrRequire(state, request.tabId);
        tab.agentPaused = false;
        if (Array.isArray(tab.agentResumeWaiters) && tab.agentResumeWaiters.length > 0) {
          const waiters = tab.agentResumeWaiters.splice(0, tab.agentResumeWaiters.length);
          for (const waiter of waiters) waiter.resolve();
        }
        void syncAgentOverlay(tab);
        break;
      }
      case 'open-bookmarks': {
        openBookmarksOverlay(ctx, state, request);
        return {opened: true};
      }
      case 'close-bookmarks': {
        destroyBookmarksOverlay(state);
        return {closed: true};
      }
      case 'close': destroyTabs(ctx, state); state.closed = true; state.layout = null; break;
      default: throw new Error('不支持此网页标签操作');
    }
    applyLayout(ctx, state);
    return publish(state);
  };
}

/**
 * 注册 IPC 处理器。
 *
 * @param ctx 共享上下文
 * @param command 命令分发函数
 * @returns {{assertSender: Function, removeHandlers: Function, setTheme: Function}}
 */
function registerIpc(ctx, {command}) {
  const {ipcMain} = ctx.deps;
  const assertSender = event => {
    const window = ctx.deps.getWindow();
    if (!window || window.isDestroyed() || event.sender !== window.webContents || !event.senderFrame || event.senderFrame !== window.webContents.mainFrame) {
      throw new Error('页面预览只能从主窗口主框架发起');
    }
    return window;
  };
  const handle = (channel, action) => ipcMain.handle(channel, (event, request) => {
    try {
      const window = assertSender(event);
      const generation = normalizeGeneration(request?.generation);
      const state = getState(ctx, window);
      if (generation < state.generation || (state.closed && generation <= state.generation)) throw new Error('页面预览请求已过期');
      if (generation > state.generation) {
        destroyTabs(ctx, state); state.generation = generation; state.revision = 0; state.closed = false; state.layout = null;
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
    applyLayout(ctx, state);
    return {applied: true};
  });
  ipcMain.handle(CHANNELS.labels, (event, request) => {
    try {
      assertSender(event);
      ctx.menuLabels = normalizeMenuLabels(request);
      return {ok: true, data: {applied: true}};
    } catch (error) { return {ok: false, error: error.message}; }
  });
  const removeHandlers = () => {
    ipcMain.removeHandler(CHANNELS.command);
    ipcMain.removeHandler(CHANNELS.layout);
    ipcMain.removeHandler(CHANNELS.labels);
  };
  return {assertSender, removeHandlers, setTheme: isDark => applyTheme(ctx, isDark)};
}

/** 释放全部会话与幕后宿主窗口。 */
function closeAll(ctx) {
  for (const state of [...ctx.states.values()]) release(ctx, state);
  if (ctx.offstageHost && !ctx.offstageHost.isDestroyed()) ctx.offstageHost.destroy();
  ctx.offstageHost = null;
}

module.exports = {createCommand, registerIpc, closeAll};
