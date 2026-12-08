/**
 * 网页视图的摆放：面板可见时贴面板矩形，收起时搬到幕后宿主窗口。
 *
 * <p>视图在主窗口里一旦不可见（或被摆到窗口外），Chromium 会把视口算成 0×0，
 * 页面按零尺寸排版——懒加载不触发、IntersectionObserver 与响应式断点全错，截图也是空的。
 * 所以「收起」不是隐藏视图，而是换一个窗口挂它。</p>
 */

const {HIDDEN_VIEW_SIZE, VIEW_BG_COLORS} = require('./contract.cjs');
const {destroyBookmarksOverlay, sendBookmarksAction} = require('./bookmarks-overlay.cjs');

/** 按当前主题刷新视图底色，避免重排/重绘瞬间透出默认白底。 */
function applyViewTheme(ctx, view) {
  if (typeof view?.setBackgroundColor === 'function') {
    view.setBackgroundColor(ctx.darkTheme ? VIEW_BG_COLORS.dark : VIEW_BG_COLORS.light);
  }
}

/** 切换明暗：更新所有已存在标签的视图底色。 */
function applyTheme(ctx, isDark) {
  ctx.darkTheme = Boolean(isDark);
  for (const state of ctx.states.values()) {
    for (const tab of state.tabs.values()) applyViewTheme(ctx, tab.view);
  }
}

/**
 * 幕后宿主窗口：面板收起后，标签的原生视图搬到这里继续渲染。
 *
 * <p>用 CDP 的 {@code Emulation.setDeviceMetricsOverride} 给隐藏视图补视口，实测会
 * 把浏览器进程卡死（Promise 永不返回），所以只能换窗口而不是改视口。</p>
 */
function offstageHostWindow(ctx) {
  if (ctx.offstageHost && !ctx.offstageHost.isDestroyed()) return ctx.offstageHost;
  ctx.offstageHost = typeof ctx.deps.createOffstageHost === 'function' ? ctx.deps.createOffstageHost(HIDDEN_VIEW_SIZE) : null;
  return ctx.offstageHost;
}

/** 换宿主：先摘再挂，免得同一视图同时挂在两个窗口里。 */
function reparentView(state, tab, parent) {
  const current = tab.parent ?? state.window;
  if (current === parent) return;
  if (current && typeof current.isDestroyed === 'function' && !current.isDestroyed()) {
    try { current.contentView.removeChildView(tab.view); } catch {}
  }
  try { parent.contentView.addChildView(tab.view); } catch {}
  tab.parent = parent;
}

/** 按缓存签名更新视图矩形与可见性，未变化时跳过无意义重排。 */
function applyTabBounds(tab, bounds, visible) {
  const parent = tab.parent || null;
  const prev = tab._lastLayout;
  const nextX = bounds ? bounds.x : (prev ? prev.x : 0);
  const nextY = bounds ? bounds.y : (prev ? prev.y : 0);
  const nextW = bounds ? bounds.width : (prev ? prev.width : 0);
  const nextH = bounds ? bounds.height : (prev ? prev.height : 0);
  if (prev
    && prev.parent === parent
    && prev.visible === visible
    && (!bounds || (prev.x === nextX && prev.y === nextY && prev.width === nextW && prev.height === nextH))) {
    return;
  }
  if (bounds) tab.view.setBounds(bounds);
  tab.view.setVisible(visible);
  tab._lastLayout = {parent, x: nextX, y: nextY, width: nextW, height: nextH, visible};
}

/**
 * 按面板矩形摆放原生视图；面板收起时把视图搬进幕后宿主窗口。
 *
 * <p>{@code tab.offstage} 是「对用户不可见」的唯一判据：输入通道据此决定走原生还是 CDP，
 * 截图据此决定去哪儿量视口。视图的 {@code getVisible()} 不能当依据。</p>
 */
function applyLayout(ctx, state) {
  const scale = state.host.getZoomFactor();
  const [width, height] = state.window.getContentSize();
  const fullscreenTab = state.fullscreenTabId ? state.tabs.get(state.fullscreenTabId) : null;
  if (fullscreenTab) {
    if (ctx.offstageHost && !ctx.offstageHost.isDestroyed() && ctx.offstageHost.isVisible()) {
      ctx.offstageHost.hide();
    }
    if (state.bookmarksView) {
      destroyBookmarksOverlay(state);
      sendBookmarksAction(state, 'close');
    }
    for (const tab of state.tabs.values()) {
      tab.offstage = false;
      reparentView(state, tab, state.window);
      if (tab === fullscreenTab) {
        applyTabBounds(tab, {x: 0, y: 0, width, height}, true);
      } else {
        applyTabBounds(tab, null, false);
      }
    }
    return;
  }
  const rect = state.layout?.bounds ?? {x: 0, y: 0, width: 0, height: 0};
  const panelVisible = Boolean(state.layout?.visible);
  const x = Math.max(0, Math.min(width, Math.round(rect.x * scale)));
  const y = Math.max(0, Math.min(height, Math.round(rect.y * scale)));
  const right = Math.max(x, Math.min(width, Math.round((rect.x + rect.width) * scale)));
  const bottom = Math.max(y, Math.min(height, Math.round((rect.y + rect.height) * scale)));
  const host = panelVisible ? state.window : offstageHostWindow(ctx);
  if (host && host !== state.window) {
    // 屏幕外真正显示出来才有合成帧（截图靠它）；不抢焦点、不进任务栏，用户看不到
    if (typeof host.isVisible === 'function' && !host.isVisible()) host.showInactive();
  } else if (ctx.offstageHost && !ctx.offstageHost.isDestroyed() && ctx.offstageHost.isVisible()) {
    ctx.offstageHost.hide();
  }
  for (const tab of state.tabs.values()) {
    tab.offstage = !panelVisible;
    if (!host) {
      applyTabBounds(tab, {x, y, width: right - x, height: bottom - y}, Boolean(panelVisible && tab.id === state.activeTabId && tab.url && right > x && bottom > y));
      continue;
    }
    reparentView(state, tab, host);
    if (panelVisible) {
      applyTabBounds(tab, {x, y, width: right - x, height: bottom - y}, Boolean(tab.id === state.activeTabId && tab.url && right > x && bottom > y));
    } else {
      applyTabBounds(tab, {x: 0, y: 0, width: HIDDEN_VIEW_SIZE.width, height: HIDDEN_VIEW_SIZE.height}, true);
    }
  }
  if (state.bookmarksView && !panelVisible) {
    destroyBookmarksOverlay(state);
    sendBookmarksAction(state, 'close');
  }
}

module.exports = {applyViewTheme, applyTheme, offstageHostWindow, reparentView, applyLayout};
