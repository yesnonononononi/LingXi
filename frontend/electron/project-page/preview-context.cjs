/**
 * 网页预览的共享上下文：把原先散落在闭包里的可变状态收成一个显式对象。
 *
 * <p>只放「谁都要看、谁都可能改」的状态与纯投影（快照/发布）；标签的创建销毁、
 * 视图摆放、命令分发都不在这里，避免这个文件退化成第二个巨型闭包。</p>
 */

const {CHANNELS, DEFAULT_MENU_LABELS, isAgentGlowActive} = require('./contract.cjs');

/**
 * 建立一次注册期间的共享上下文。
 *
 * @param deps Electron 能力与外部注入（ipcMain / session / WebContentsView / 主题等）
 * @returns 上下文对象，后续所有模块以它作为唯一协作面
 */
function createPreviewContext(deps) {
  const ctx = {
    deps,
    /** 主窗口 webContents.id → 预览会话状态 */
    states: new Map(),
    /** 标签 webContents.id → 标签，网络采集与快照都靠它定位 */
    tabsByContentsId: new Map(),
    /** webRequest 在途请求：只保存等响应头/完成所需的最小上下文 */
    pendingRequests: new Map(),
    /** 远程内容专用分区，首次建标签时懒创建 */
    previewSession: null,
    /** 面板收起时承载标签视图的隐藏窗口（懒建，随 close 销毁） */
    offstageHost: null,
    /** 菜单文案由渲染层按当前语言推送，主进程不做翻译 */
    menuLabels: DEFAULT_MENU_LABELS,
    darkTheme: Boolean(deps.nativeTheme?.shouldUseDarkColors),
    networkSeq: 0,
  };
  ctx.nextRequestId = () => `req-${++ctx.networkSeq}`;
  return ctx;
}

/** 标签快照；{@code revision} 单调递增，前端据此丢弃过期回执。 */
function snapshot(state) {
  return {
    generation: state.generation,
    revision: ++state.revision,
    activeTabId: state.activeTabId,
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
  };
}

/** 生成快照并推给渲染层，返回同一份快照给调用方复用。 */
function publish(state) {
  const value = snapshot(state);
  if (!state.host.isDestroyed()) state.host.send(CHANNELS.event, value);
  return value;
}

module.exports = {createPreviewContext, snapshot, publish};
