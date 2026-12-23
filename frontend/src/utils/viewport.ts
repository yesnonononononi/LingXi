/** 主窗口最小逻辑尺寸，与 frontend/src-tauri/tauri.conf.json 的 app.windows[0].minWidth/minHeight 同源。 */
export const WINDOW_MIN_SIZE = {width: 720, height: 640} as const;

/**
 * 视口是否真正呈现在用户面前（唯一判据）。
 *
 * <p>两种「假视口」都不能当布局输入：隐藏到托盘 / 切后台时 `document.hidden` 为真；
 * 窗口最小化后 Windows 把窗口压成任务栏图标尺寸，WebView2 报的视口随之塌成 144×18，
 * 而 `document.hidden` 仍是 false、`visibilityState` 仍是 visible（实测）。
 * 比主窗口最小尺寸还小的视口不可能是真窗口，因此判据看的是**尺寸下限**而不是 hidden。</p>
 *
 * <p>踩过的后果：最小化期间的 144×18 被窄窗规则当成「用户把窗口缩窄了」⇒ 侧栏自动收起，
 * 还原时再从 0 缓动撑开（整页弹性偏移、原生子 WebView 逐帧追不上位移）；
 * 预览面板会把最大化宽度记成退化值；原生子 WebView 的坐标会被推成图标尺寸。</p>
 */
export function isViewportVisible(): boolean {
  if (typeof document === 'undefined' || typeof window === 'undefined') return false;
  return !document.hidden
    && window.innerWidth >= WINDOW_MIN_SIZE.width
    && window.innerHeight >= WINDOW_MIN_SIZE.height;
}

/**
 * 浮层可用的视口尺寸（唯一口径）。
 *
 * <p>为什么不能直接用 `window.innerHeight`：Windows 上最大化窗口会一直延伸到屏幕底边，
 * 任务栏是浮在窗口**之上**的一层，那段高度照样算进 `innerHeight`。浮层贴着它夹取，
 * 底边就被任务栏切掉（问 AI 浮层踩过：正文下半截和复制按钮整块不见）。</p>
 *
 * <p>`screen.availHeight` 是系统去掉任务栏与系统保留区之后的可用高度，减去窗口在屏幕上的偏移，
 * 就是窗口内真正能看见的高度。单位和 `innerHeight` 一样是 CSS 像素（Chromium 已按缩放换算）。</p>
 *
 * <p>取两者的**较小值**：窗口没最大化时 `innerWidth/innerHeight` 才是真约束，
 * 不能因为屏幕大就把浮层放到窗口外去。</p>
 */

/** 浮层可用的视口尺寸（CSS 像素）。 */
export interface FloatingViewport {
  readonly width: number;
  readonly height: number;
}

/**
 * 算出浮层可用的视口尺寸。
 *
 * @returns 同时受窗口大小与系统可用区约束的尺寸
 */
export function resolveViewportSize(): FloatingViewport {
  const screen = window.screen;
  // 窗口左上角可能为负（贴边最大化时 Windows 会给出 -8 之类的边框补偿），负数按 0 算
  const offsetX = Math.max(0, window.screenX || 0);
  const offsetY = Math.max(0, window.screenY || 0);
  const availableWidth = (screen?.availWidth ?? 0) - offsetX;
  const availableHeight = (screen?.availHeight ?? 0) - offsetY;
  return {
    width: availableWidth > 0 ? Math.min(window.innerWidth, availableWidth) : window.innerWidth,
    height: availableHeight > 0 ? Math.min(window.innerHeight, availableHeight) : window.innerHeight,
  };
}
