import {onScopeDispose, ref, type Ref} from 'vue';
import {isViewportVisible, WINDOW_MIN_SIZE} from '../utils/viewport';

/** 窄窗口阈值（CSS px）：窗口最小宽度 800，1100 以下展开侧栏会把对话列压到不可用。 */
export const SIDEBAR_AUTO_COLLAPSE_WIDTH = 1100;

/**
 * resize 落定前的等待时长（ms）：窗口还原途中平台会连发几帧尚未成形的宽度，
 * 只有落定后的宽度才是用户真正看到的窗口宽度。
 */
export const SIDEBAR_RESIZE_SETTLE_MS = 120;

/**
 * 视口来源：窗口能力由宿主注入，测试用假视口替代真实 `window`。
 *
 * <p>composable 在 setup 阶段就要读宽度定首帧，直接摸 `window` 会让 Node 里装配
 * {@code useChatWorkspace} 的用例整体炸掉（模型 ID 精度、初始化写入顺序都踩过）。</p>
 */
export interface SidebarViewport {
  /** 当前视口宽度（CSS px）。 */
  width(): number;
  /** 视口是否真正呈现给用户；最小化 / 隐藏到托盘期间为 false。 */
  visible(): boolean;
  /** 订阅「宽度或可见性变化」，返回取消订阅函数。 */
  onResize(listener: () => void): () => void;
}

/** 浏览器视口：生产环境（WebView2）下唯一的真实来源。 */
export const BROWSER_VIEWPORT: SidebarViewport = {
  width: () => window.innerWidth,
  visible: () => isViewportVisible(),
  onResize: listener => {
    window.addEventListener('resize', listener);
    // 可见性本身也算「视口变了」：还原后要按落定宽度重判一次，隐藏期间则一律不判。
    document.addEventListener('visibilitychange', listener);
    return () => {
      window.removeEventListener('resize', listener);
      document.removeEventListener('visibilitychange', listener);
    };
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
  // 比主窗口最小尺寸还窄的宽度不是真窗口：窗口最小化后 WebView2 会把视口压成 144×18（实测）
  // 并派发 resize，拿它判定会自动收起侧栏，窗口还原时整列再从 0 缓动撑开造成整页弹性偏移。
  if (!Number.isFinite(width) || width < WINDOW_MIN_SIZE.width) return state;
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
 * <p>判定只认**用户看得见的落定宽度**：最小化 / 隐藏到托盘期间、以及还原途中那几帧瞬态宽度
 * 都不代表用户把窗口缩窄了。把瞬态值算进去会先把侧栏收起、还原时再从 0 缓动撑开 ——
 * 整页跟着弹性偏移，浮在 DOM 之上的原生子 WebView 也追不上那 300ms 的位移。</p>
 *
 * @param isCollapsed 侧栏折叠状态（ChatView 与顶栏按钮共用的唯一真源）
 * @param viewport 视口来源，默认读浏览器窗口；测试注入假视口
 */
export function useSidebarAutoCollapse(isCollapsed: Ref<boolean>, viewport: SidebarViewport = BROWSER_VIEWPORT) {
  /** 当前视口是否处于窄区间：其它窄窗布局（如设置面板）也读它，阈值只此一处。 */
  const isNarrowViewport = ref(false);
  let autoCollapsed = false;
  let settleTimer: ReturnType<typeof setTimeout> | undefined;

  const applyWidth = (width: number): void => {
    // 不可见期间的宽度是平台给的瞬态值（0 或尚未成形的小值），不构成「用户把窗口缩窄了」。
    if (!viewport.visible()) return;
    const next = nextSidebarAutoCollapse(
      {narrow: isNarrowViewport.value, collapsed: isCollapsed.value, autoCollapsed},
      width
    );
    isNarrowViewport.value = next.narrow;
    isCollapsed.value = next.collapsed;
    autoCollapsed = next.autoCollapsed;
  };

  const handleResize = (): void => {
    clearTimeout(settleTimer);
    settleTimer = setTimeout(() => {
      settleTimer = undefined;
      applyWidth(viewport.width());
    }, SIDEBAR_RESIZE_SETTLE_MS);
  };

  // 首帧就要定下来：迟一步（等 resize 落定）会让窄窗启动时先展开再收起地闪一下。
  applyWidth(viewport.width());
  const unsubscribe = viewport.onResize(handleResize);
  onScopeDispose(() => {
    clearTimeout(settleTimer);
    unsubscribe();
  });

  /** 手动开合的唯一入口：用户的显式动作优先，先摘掉「本次收起是自动的」标记。 */
  const toggleCollapsed = (): void => {
    autoCollapsed = false;
    isCollapsed.value = !isCollapsed.value;
  };

  return {isNarrowViewport, toggleCollapsed};
}
