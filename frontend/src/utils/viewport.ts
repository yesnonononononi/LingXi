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
