import {onBeforeUnmount, onMounted, ref, type Ref} from 'vue';

/** 窄窗口阈值（CSS px）：窗口最小宽度 800，1100 以下展开侧栏会把对话列压到不可用。 */
export const SIDEBAR_AUTO_COLLAPSE_WIDTH = 1100;

/**
 * 视口来源：窗口能力由宿主注入，测试用假视口替代真实 `window`。
 *
 * <p>composable 在 setup 阶段就要读宽度定首帧，直接摸 `window` 会让 Node 里装配
 * {@code useChatWorkspace} 的用例整体炸掉（模型 ID 精度、初始化写入顺序都踩过）。</p>
 */
export interface SidebarViewport {
  /** 当前视口宽度（CSS px）。 */
  width(): number;
  /** 订阅宽度变化，返回取消订阅函数。 */
  onResize(listener: () => void): () => void;
}

/** 浏览器视口：生产环境（WebView2）下唯一的真实来源。 */
export const BROWSER_VIEWPORT: SidebarViewport = {
  width: () => window.innerWidth,
  onResize: listener => {
    window.addEventListener('resize', listener);
    return () => window.removeEventListener('resize', listener);
  },
};

/** 自动收起的判定状态：`narrow` 是当前视口分区，`autoCollapsed` 记录本次收起是否由自动逻辑造成。 */
export interface SidebarAutoCollapseState {
  narrow: boolean;
  collapsed: boolean;
  autoCollapsed: boolean;
}

/**
 * 视口宽度变化后的下一份状态。
 *
 * <p>判定只在**跨越阈值那一刻**发生：同一区间内的连续 resize 不重复写状态，所以窄区间里
 * 用户手动展开的侧栏不会被下一帧悄悄收回去。离开窄区间只恢复「自动收起」的那一次，
 * 用户在宽窗口里自己收起的侧栏不会因为窗口一闪又冒出来。</p>
 *
 * @param state 当前状态（`autoCollapsed` 由手动开合入口置 false）
 * @param width 视口宽度（CSS px）
 * @param threshold 窄区间上界，默认 {@link SIDEBAR_AUTO_COLLAPSE_WIDTH}
 */
export function nextSidebarAutoCollapse(
  state: SidebarAutoCollapseState,
  width: number,
  threshold: number = SIDEBAR_AUTO_COLLAPSE_WIDTH
): SidebarAutoCollapseState {
  const narrow = width <= threshold;
  if (narrow === state.narrow) return state;
  if (narrow) {
    return state.collapsed
      ? {...state, narrow}
      : {narrow, collapsed: true, autoCollapsed: true};
  }
  return state.autoCollapsed
    ? {narrow, collapsed: false, autoCollapsed: false}
    : {...state, narrow};
}

/**
 * 窄窗口下侧栏自动让位。
 *
 * <p>窗口宽度 ≤ {@link SIDEBAR_AUTO_COLLAPSE_WIDTH} 时自动收起侧栏，把整整 256px 还给对话列；
 * 回到阈值以上时再展开。状态迁移全在 {@link nextSidebarAutoCollapse} 里，这里只负责
 * 绑定生命周期与手动开合入口。</p>
 *
 * @param isCollapsed 侧栏折叠状态（ChatView 与顶栏按钮共用的唯一真源）
 * @param viewport 视口来源，默认读浏览器窗口；测试注入假视口
 */
export function useSidebarAutoCollapse(isCollapsed: Ref<boolean>, viewport: SidebarViewport = BROWSER_VIEWPORT) {
  /** 当前视口是否处于窄区间：其它窄窗布局（如设置面板）也读它，阈值只此一处。 */
  const isNarrowViewport = ref(false);
  let autoCollapsed = false;

  const applyWidth = (width: number): void => {
    const next = nextSidebarAutoCollapse(
      {narrow: isNarrowViewport.value, collapsed: isCollapsed.value, autoCollapsed},
      width
    );
    isNarrowViewport.value = next.narrow;
    isCollapsed.value = next.collapsed;
    autoCollapsed = next.autoCollapsed;
  };

  const handleResize = (): void => applyWidth(viewport.width());

  // 首帧就要定下来：迟一步（onMounted 才判定）会让窄窗启动时先展开再收起地闪一下。
  applyWidth(viewport.width());
  let unsubscribe: (() => void) | undefined;
  onMounted(() => { unsubscribe = viewport.onResize(handleResize); });
  onBeforeUnmount(() => { unsubscribe?.(); });

  /** 手动开合的唯一入口：用户的显式动作优先，先摘掉「本次收起是自动的」标记。 */
  const toggleCollapsed = (): void => {
    autoCollapsed = false;
    isCollapsed.value = !isCollapsed.value;
  };

  return {isNarrowViewport, toggleCollapsed};
}
