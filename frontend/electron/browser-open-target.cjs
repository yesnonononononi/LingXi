'use strict';
/**
 * 打开网页时该落在哪个标签。
 *
 * <p>只回答「落点」，不碰 Electron：建标签由调用方注入 {@code createTab}，
 * 这样规则可以在没有 Electron 的环境里逐条断言。</p>
 *
 * <p><b>为什么必须有单一真源</b>：地址栏、书签、MCP 的 {@code browser_navigate} 三处都要开网页，
 * 各写一份判定就会漂移 —— 一处复用空标签、另一处狂开新页，用户看到的是「打开新网页把当前页顶掉了」
 * 或者「同一页面叠了一排标签」。</p>
 *
 * <p>判定顺序（先复用，再新建）：</p>
 * <ol>
 *   <li>当前标签就是目标地址 —— 已经在这页了，别叠；</li>
 *   <li>当前标签是空白（从未导航）—— 复用它，既不打扰用户，也不留一条空页；</li>
 *   <li>已有标签开着同一地址 —— 激活它，挡住「同一页面无限叠加」；</li>
 *   <li>以上都不成立才新建。</li>
 * </ol>
 *
 * @param state    {{tabs: Map, activeTabId: string}} 标签状态
 * @param url      已归一化的目标地址
 * @param createTab 新建标签并返回它
 */
function resolveOpenTarget(state, url, createTab) {
  const active = state.tabs.get(state.activeTabId);
  if (active && active.url === url) return active;
  if (active && !active.url) return active;
  const sameUrl = [...state.tabs.values()].find(tab => tab.url === url);
  if (sameUrl) {
    state.activeTabId = sameUrl.id;
    return sameUrl;
  }
  return createTab(state);
}

module.exports = {resolveOpenTarget};
