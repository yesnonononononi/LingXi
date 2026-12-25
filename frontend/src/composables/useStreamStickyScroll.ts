import {onBeforeUnmount, ref, watch} from 'vue';

/** 距底部多少像素以内视为「已经回到最底部」。 */
const BOTTOM_THRESHOLD = 24;

export interface StreamStickyScrollOptions {
  /** 内容指纹：只要有任何一段流式内容在增长，返回值就应该变化。 */
  streamSignature: () => string;
  /** 参与贴底的框 id，顺序无关；不存在的框会被跳过。 */
  boxIds: () => string[];
  /**
   * 框首次挂载时是否贴底并保持跟随，缺省为 true。
   *
   * 正在流式的框必须为 true（首个分片落地那一刻 scrollTop 还是 0，不贴底就等于从顶部开始追）；
   * 已经定型的历史内容应返回 false —— 让用户从头读，且避免它被别处的增量顶到底部。
   */
  shouldStickOnMount?: (id: string) => boolean;
  /**
   * 流式期间是否锁定内容最小高度底线（默认 false）。
   *
   * <p>用于思考框等在流式输出中可能因 Markdown 闭合或渐进节点回收发生瞬间缩高的容器：
   * 保持单调递增的最小高度底线，防止浏览器将 `scrollTop` 向下钳制造成可见文字整段下沉。</p>
   */
  lockMinHeight?: (id: string) => boolean;
  /**
   * 是否通过 ResizeObserver 观察框及内容子树的非签名触发重排（默认 false）。
   *
   * <p>用于覆盖不改变 `streamSignature` 的内部重排（例如动画节点清理、异步代码着色）。</p>
   */
  observeContentResize?: boolean;
}

export interface StreamStickyScroll {
  /** 绑定到滚动容器：`:ref="(el) => setBoxRef(id, el)"`。 */
  setBoxRef: (id: string, el: unknown) => void;
  /** 绑定到滚动容器：`@scroll="handleScroll(id, $event)"`。 */
  handleScroll: (id: string, event: Event) => void;
  /** 该框是否还在跟随底部（供「回到底部」入口显隐）。 */
  isFollowing: (id: string) => boolean;
  /** 强制恢复跟随并贴底。 */
  scrollToBottom: (id: string) => void;
  /**
   * 暂停该框的自动贴底（用户接管）。
   *
   * <p>用于「高度变化由用户手势引起、不是流式增量」的场景：展开工具详情、折叠思考行等。
   * 这类变化会让外层框的内容变高，若仍按跟随贴底，刚展开、正要读的那一块会被顶出视野 ——
   * 表现就是「点开详情，滚动框停在最下方，看不到内容开头」。用户滚回底部即自动恢复跟随。</p>
   */
  pauseFollowing: (id: string) => void;
}

/**
 * 流式内容滚动框的自动贴底。
 *
 * 跟随与否只认「用户自己的手势」，不认「此刻是否贴近底部」：这类框通常是首个分片落地时才挂载的，
 * 那一刻 scrollTop 还是 0，若按「贴近底部」判断，首屏就超出一屏的内容会被判成「用户已经滚走了」，
 * 之后每个分片只会让距离更大 —— 贴底动作就此永久丢失，用户只能手动往底部拖。
 * 因此这里只在「当前位置低于上一次程序贴底的位置」时才判定为用户上滑、停止跟随。
 *
 * 停止跟随只影响新的增量，不改变用户当前阅读位置；用户滚回底部或点击回到底部即恢复。
 */
export function useStreamStickyScroll(options: StreamStickyScrollOptions): StreamStickyScroll {
  // ⚠️ 必须是**非响应式**容器：存进 ref 的元素会被 Vue 包成 reactive 代理，
  // 而弱引用表的键来自事件里的原始元素 —— 代理与原始元素不是同一个对象，
  // WeakMap/WeakSet 查询会全部落空（表现为「用户上滑」永远判定不出来）。
  const boxRefs: Record<string, HTMLElement | null> = {};
  const followState = ref<Record<string, boolean>>({});
  // 已初始化过的框元素：内联 ref 回调在每次重渲染都会被重新触发，用它区分「新挂载」与「重复回调」。
  const initializedBoxes = new WeakSet<HTMLElement>();
  // 上一次由程序贴底写入的位置，用来把「程序滚动」与「用户上滑」区分开。
  const stickTargets = new WeakMap<HTMLElement, number>();
  // 上一次观测到的最大可滚高度，用来区分「内容收缩被浏览器钳制」与「用户主动上滑」。
  const lastMaxScrollTops = new WeakMap<HTMLElement, number>();
  // 流式单调高度底线状态（谁置位：lockMinHeight(id) 为真且内部自然高度刷新高点时由 syncHeightFloor 置位；
  // 谁清除：① lockMinHeight(id) 翻为 false 时由 syncHeightFloor 清空 minHeight 并删除状态；
  // ② box.clientWidth 发生变化时重置；③ setBoxRef(id, null) 与 onBeforeUnmount 时清理）。
  const floorStates = new WeakMap<HTMLElement, { floor: number; width: number; content: HTMLElement | null }>();
  const boxObservers = new Map<string, {
    box: HTMLElement;
    observer: ResizeObserver;
    content: Element | null;
    inner: Element | null;
  }>();
  const shouldStickOnMount = options.shouldStickOnMount ?? (() => true);
  const lockMinHeight = options.lockMinHeight ?? (() => false);
  let rafId: number | null = null;

  /** 判定元素是否具有可写的内联样式对象（兼容单测中的轻量 FakeBox 桩）。 */
  const hasStyle = (el: unknown): el is HTMLElement =>
    typeof el === 'object' && el !== null && 'style' in el && (el as { style?: unknown }).style != null;

  /** 判定元素是否可读取布局边界矩形。 */
  const isLayoutElement = (el: unknown): el is HTMLElement =>
    hasStyle(el) && typeof (el as { getBoundingClientRect?: unknown }).getBoundingClientRect === 'function';

  /** 可滚动的最大位置；拿不到布局几何时返回 null（如无 DOM 的组件测试）。 */
  const resolveMaxScrollTop = (box: HTMLElement): number | null => {
    const scrollHeight = box.scrollHeight;
    const clientHeight = box.clientHeight;
    if (!Number.isFinite(scrollHeight) || !Number.isFinite(clientHeight)) return null;
    return scrollHeight - clientHeight;
  };

  const isNearBottom = (box: HTMLElement): boolean => {
    const maxScrollTop = resolveMaxScrollTop(box);
    // 没有几何信息时按「在底部」处理，不让缺失的布局把跟随关掉。
    if (maxScrollTop === null || !Number.isFinite(box.scrollTop)) return true;
    return maxScrollTop - box.scrollTop <= BOTTOM_THRESHOLD;
  };

  /** 未显式标记即视为跟随，保证新挂载的框默认贴底。 */
  const isFollowing = (id: string): boolean => followState.value[id] !== false;

  /**
   * 仅在流式锁定高度且处于自动跟随态时关闭原生 scroll anchoring，
   * 避免上方滚出视口的内容收缩时浏览器自动下调 `scrollTop` 误触发上滑判定；
   * 暂停跟随或流式结束立即清空，交还浏览器原生锚定。
   */
  const syncOverflowAnchor = (id: string, box: HTMLElement) => {
    if (!hasStyle(box)) return;
    box.style.overflowAnchor = lockMinHeight(id) && isFollowing(id) ? 'none' : '';
  };

  const clearHeightFloor = (box: HTMLElement) => {
    const state = floorStates.get(box);
    if (state?.content && hasStyle(state.content)) {
      state.content.style.minHeight = '';
    }
    floorStates.delete(box);
  };

  /** 测量内容内层自然高度（只读 inner 不读被锁 minHeight 的 content，杜绝 HiDPI 子像素反馈循环）。 */
  const measureNaturalHeight = (inner: HTMLElement): number => {
    const rectHeight = inner.getBoundingClientRect().height;
    if (!Number.isFinite(rectHeight) || rectHeight <= 0) return 0;
    let collapsedBottomMargin = 0;
    if (typeof getComputedStyle === 'function' && inner.lastElementChild) {
      const parsed = Number.parseFloat(getComputedStyle(inner.lastElementChild).marginBottom);
      if (Number.isFinite(parsed) && parsed > 0) collapsedBottomMargin = parsed;
    }
    return Math.ceil(rectHeight + collapsedBottomMargin);
  };

  /** 同步单框的流式高度底线与原生锚定策略。 */
  const syncHeightFloor = (id: string, box: HTMLElement) => {
    syncOverflowAnchor(id, box);
    if (!lockMinHeight(id)) {
      clearHeightFloor(box);
      return;
    }
    const content = box.firstElementChild;
    const inner = content?.firstElementChild;
    if (!hasStyle(content) || !isLayoutElement(inner)) return;

    const width = Number.isFinite(box.clientWidth) ? box.clientWidth : 0;
    let state = floorStates.get(box);
    if (!state || state.content !== content || (state.width > 0 && width > 0 && Math.abs(width - state.width) > 1)) {
      content.style.minHeight = '';
      state = { floor: 0, width, content };
      floorStates.set(box, state);
    } else if (width > 0) {
      state.width = width;
    }

    const measured = measureNaturalHeight(inner);
    if (measured > state.floor) {
      state.floor = measured;
      content.style.minHeight = `${measured}px`;
    }
  };

  const syncAllBoxFloors = () => {
    for (const id of options.boxIds()) {
      const box = boxRefs[id];
      if (box) syncHeightFloor(id, box);
    }
  };

  const disconnectBoxObserver = (id: string) => {
    const entry = boxObservers.get(id);
    if (!entry) return;
    entry.observer.disconnect();
    boxObservers.delete(id);
  };

  const observeBoxContent = (id: string, box: HTMLElement) => {
    if (!options.observeContentResize || typeof ResizeObserver === 'undefined') return;
    if (typeof Element === 'undefined' || !(box instanceof Element)) return;
    const existing = boxObservers.get(id);
    if (existing?.box === box) return;
    disconnectBoxObserver(id);

    const state = {
      box,
      observer: null as unknown as ResizeObserver,
      content: null as Element | null,
      inner: null as Element | null,
    };
    const syncObservedChildren = () => {
      const content = box.firstElementChild;
      const inner = content?.firstElementChild ?? null;
      if (content && content !== state.content) {
        state.content = content;
        state.observer.observe(content);
      }
      if (inner && inner !== state.inner) {
        state.inner = inner;
        state.observer.observe(inner);
      }
    };
    state.observer = new ResizeObserver(() => {
      syncObservedChildren();
      syncHeightFloor(id, box);
      if (isFollowing(id)) stickToBottom(id);
    });
    state.observer.observe(box);
    syncObservedChildren();
    boxObservers.set(id, state);
  };

  const stickToBottom = (id: string) => {
    const box = boxRefs[id];
    if (!box) return;
    syncHeightFloor(id, box);
    const maxScrollTop = resolveMaxScrollTop(box);
    if (maxScrollTop === null) return;
    box.scrollTop = maxScrollTop;
    // 记录浏览器实际钳制落定后的 scrollTop，防止 HiDPI 缩放下浮点偏差误判为用户上滑。
    stickTargets.set(box, Number.isFinite(box.scrollTop) ? box.scrollTop : maxScrollTop);
    lastMaxScrollTops.set(box, maxScrollTop);
  };

  const stickFollowingBoxes = () => {
    for (const id of options.boxIds()) {
      const box = boxRefs[id];
      if (!box) continue;
      if (isFollowing(id)) stickToBottom(id);
      else syncHeightFloor(id, box);
    }
  };

  /** 补一帧再贴一次：分片落地后内容可能还有一次换行重排。无 rAF 的环境（组件测试）直接跳过。 */
  const scheduleStick = () => {
    if (typeof requestAnimationFrame !== 'function') return;
    if (rafId !== null) cancelAnimationFrame(rafId);
    rafId = requestAnimationFrame(() => {
      rafId = null;
      stickFollowingBoxes();
    });
  };

  const setBoxRef = (id: string, el: unknown) => {
    const box = (el as HTMLElement | null) ?? null;
    if (!box) {
      const previous = boxRefs[id];
      if (previous) {
        clearHeightFloor(previous);
        if (hasStyle(previous)) previous.style.overflowAnchor = '';
      }
      disconnectBoxObserver(id);
      delete boxRefs[id];
      return;
    }
    boxRefs[id] = box;
    observeBoxContent(id, box);
    if (initializedBoxes.has(box)) return;
    // 新挂载的框没有「用户看过的位置」需要保留，策略由调用方给（见 shouldStickOnMount）。
    initializedBoxes.add(box);
    const follow = shouldStickOnMount(id);
    followState.value[id] = follow;
    syncHeightFloor(id, box);
    if (!follow) return;
    stickToBottom(id);
    scheduleStick();
  };

  const handleScroll = (id: string, event: Event) => {
    const box = event.target as HTMLElement | null;
    if (!box) return;
    const maxScrollTop = resolveMaxScrollTop(box);
    const prevMax = lastMaxScrollTops.get(box);
    const layoutShrank = maxScrollTop !== null && prevMax !== undefined && maxScrollTop < prevMax - 0.5;
    if (maxScrollTop !== null) lastMaxScrollTops.set(box, maxScrollTop);

    // 先判用户主动上滑（非内容收缩钳制）：即便仍在 24px 底部区内轻滑，也立刻退出跟随，
    // 避免后续 ResizeObserver 或增量把它强行拉回最底。
    const target = stickTargets.get(box);
    if (!layoutShrank && target !== undefined && Number.isFinite(box.scrollTop) && box.scrollTop < target - 1) {
      followState.value[id] = false;
      stickTargets.set(box, box.scrollTop);
      syncOverflowAnchor(id, box);
      return;
    }

    // 回到最底部（滚轮、拖滚动条、触屏、键盘或内容回缩钳制在底）即保持/恢复跟随。
    if (isNearBottom(box)) {
      followState.value[id] = true;
      // 同步当前实际 scrollTop 为高水位，避免前期高度轻微回缩残留旧值误伤后续增量。
      if (Number.isFinite(box.scrollTop)) stickTargets.set(box, box.scrollTop);
      syncOverflowAnchor(id, box);
    }
  };

  const scrollToBottom = (id: string) => {
    followState.value[id] = true;
    stickToBottom(id);
    scheduleStick();
  };

  /**
   * 用户接管：只关掉「跟随」，不动当前位置。
   *
   * <p>不做贴底也不回滚 —— 用户当前看到的位置就是他要读的位置；跟随关掉后，后续的尺寸变化与流式增量
   * 都不会再拽动它，直到用户自己滚回底部（`handleScroll` 的 `isNearBottom` 分支恢复跟随）。</p>
   */
  const pauseFollowing = (id: string) => {
    followState.value[id] = false;
    const box = boxRefs[id];
    if (box) syncOverflowAnchor(id, box);
  };

  watch(
    () => options.streamSignature(),
    () => {
      syncAllBoxFloors();
      stickFollowingBoxes();
      scheduleStick();
    },
    { flush: 'post' }
  );

  onBeforeUnmount(() => {
    if (rafId !== null) {
      cancelAnimationFrame(rafId);
      rafId = null;
    }
    for (const id of [...boxObservers.keys()]) {
      disconnectBoxObserver(id);
    }
    for (const box of Object.values(boxRefs)) {
      if (!box) continue;
      clearHeightFloor(box);
      if (hasStyle(box)) box.style.overflowAnchor = '';
    }
  });

  return { setBoxRef, handleScroll, isFollowing, scrollToBottom, pauseFollowing };
}
