import {onScopeDispose, watch, type WatchSource} from 'vue';

/** 侧栏宽度过渡时长（ms）：与 `Sidebar.vue` aside 的 `duration-300` 同源，改一处必须改另一处。 */
export const SIDEBAR_SLIDE_MS = 300;

/**
 * 兜底清除余量（ms）：窗口隐藏、过渡被系统打断时 `transitionend` 可能不来，
 * 靠它把信号清回来 —— 清不掉等于原生子视图永久停更（一直不显示）。
 */
export const SIDEBAR_SLIDE_FALLBACK_MS = SIDEBAR_SLIDE_MS + 80;

/** 过渡信号的控制面：`settle()` 由 aside 的 `width` transitionend 调。 */
export interface SidebarSlideSignal {
  /** 落定：清掉定时器并上报 false；重复调用不重复上报。 */
  settle(): void;
}

/**
 * 侧栏宽度过渡的生命周期信号。
 *
 * <p>aside 的 `w-0 ↔ w-64` 是 300ms 宽度过渡，逐帧挤压右侧整列；浮在 DOM 之上、按窗口坐标
 * 定位的原生子 WebView2 跟不上这段位移，只能在过渡期间停更、落定后再对位。</p>
 *
 * <p>谁置位：折叠状态每次变化（顶栏按钮、应用菜单、快捷键、窄窗自动让位）。
 * 谁清除：aside 的 `width` transitionend（{@link SidebarSlideSignal.settle}），或兜底定时器
 * 超时；组件卸载（作用域销毁）时也清一次。</p>
 *
 * @param collapsed 折叠状态来源
 * @param onSlide 信号变化回调：true 进入过渡，false 落定
 */
export function useSidebarSlide(
  collapsed: WatchSource<boolean>,
  onSlide: (sliding: boolean) => void,
): SidebarSlideSignal {
  let sliding = false;
  let timer: ReturnType<typeof setTimeout> | undefined;

  const settle = (): void => {
    if (timer !== undefined) {
      clearTimeout(timer);
      timer = undefined;
    }
    if (!sliding) return;
    sliding = false;
    onSlide(false);
  };

  watch(collapsed, () => {
    if (!sliding) {
      sliding = true;
      onSlide(true);
    }
    // 连续切换（快速点两次）以最后一次变化为准重新计时，落定只看最终宽度的 transitionend。
    if (timer !== undefined) clearTimeout(timer);
    timer = setTimeout(settle, SIDEBAR_SLIDE_FALLBACK_MS);
  });

  onScopeDispose(settle);

  return {settle};
}
