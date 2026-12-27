import type {Ref} from 'vue';
import {nextTick, onBeforeUnmount, ref, watch} from 'vue';

const AUTO_SCROLL_THRESHOLD = 96; // px，距底部小于此值视为在底部

/** 组件实例可能自带滚动容器（`getContainer()`），也可能只暴露 `containerRef` / `$el`。 */
interface ScrollHost {
  getContainer?: () => HTMLElement | null;
  containerRef?: HTMLElement | null;
  $el?: HTMLElement | null;
}

/**
 * 是否为组件实例宿主（而非裸 DOM 元素）。
 * 裸元素身上没有 `getContainer` / `containerRef` / `$el` 这三个实例成员。
 */
const isScrollHost = (value: unknown): value is ScrollHost => {
  if (typeof value !== 'object' || value === null) return false;
  return 'getContainer' in value || 'containerRef' in value || '$el' in value;
};

export interface ChatScrollOptions {
  messagesContainerRef: Ref<any>;
}

export function useChatScroll(options: ChatScrollOptions) {
  const { messagesContainerRef } = options;

  const shouldAutoScroll = ref(true); // 是否处于自动跟随滚动模式
  const isNearBottom = ref(true); // 视口是否接近底部
  let isProgrammaticScrolling = false; // 是否为程序触发的滚动，避免误识别为用户主动上滑
  let programmaticScrollTimer: number | null = null;
  let scrollRafId: number | null = null;
  let resizeObserver: ResizeObserver | null = null;
  let isSmoothScrolling = false;
  let lastScrollTop = 0;
  let lastScrollHeight = 0;
  let lastClientHeight = 0;
  let lastClientWidth: number | undefined;
  let hasMetricsSnapshot = false;

  const isElementCollapsed = (el: HTMLElement): boolean =>
    (typeof el.clientWidth === 'number' && el.clientWidth <= 0) ||
    (typeof el.clientHeight === 'number' && el.clientHeight <= 0);

  const snapshotMetrics = (el: HTMLElement): void => {
    lastScrollTop = el.scrollTop;
    lastScrollHeight = el.scrollHeight;
    lastClientHeight = el.clientHeight;
    lastClientWidth = typeof el.clientWidth === 'number' ? el.clientWidth : undefined;
    hasMetricsSnapshot = true;
  };

  const getScrollElement = (): HTMLElement | null => {
    const host = messagesContainerRef.value;
    if (!isScrollHost(host)) return null;
    if (typeof host.getContainer === 'function') {
      return host.getContainer();
    }
    // 两种承载方式任选其一：显式容器引用、组件根元素。
    return host.containerRef || host.$el || null;
  };

  const updateScrollMetrics = () => {
    const el = getScrollElement();
    if (!el || isElementCollapsed(el)) return;
    const distanceToBottom = el.scrollHeight - el.scrollTop - el.clientHeight;
    isNearBottom.value = distanceToBottom <= AUTO_SCROLL_THRESHOLD;
    snapshotMetrics(el);
  };

  const handleMessagesScroll = (event: Event) => {
    const el = (event.target as HTMLElement) || getScrollElement();
    if (!el || isElementCollapsed(el)) return;

    // 代码触发的滚动期间不碰尺寸也不碰用户意图：performScrollToBottom 已经写过
    // isNearBottom 与快照，这里再读一遍 scrollHeight 只是把刚写下的 scrollTop 兑成一次强制重排。
    if (isProgrammaticScrolling) return;

    const prevScrollTop = lastScrollTop;
    const prevScrollHeight = lastScrollHeight;
    const prevClientHeight = lastClientHeight;
    const prevClientWidth = lastClientWidth;
    const hadSnapshot = hasMetricsSnapshot;

    const distanceToBottom = el.scrollHeight - el.scrollTop - el.clientHeight;
    isNearBottom.value = distanceToBottom <= AUTO_SCROLL_THRESHOLD;
    snapshotMetrics(el);

    const widthChanged =
      hadSnapshot &&
      typeof el.clientWidth === 'number' &&
      prevClientWidth !== undefined &&
      el.clientWidth !== prevClientWidth;
    const layoutShrank =
      hadSnapshot &&
      (widthChanged || el.clientHeight > prevClientHeight || el.scrollHeight < prevScrollHeight);
    const userScrolledUp = hadSnapshot && !layoutShrank && el.scrollTop < prevScrollTop - 1;

    // 用户主动向上滑动（即使只上滑几像素、尚未离开 96px 底部区）立刻退出自动吸底，
    // 防止后续 ResizeObserver 或窗口重算把视口强行拉回最底。
    if (distanceToBottom > AUTO_SCROLL_THRESHOLD || userScrolledUp) {
      shouldAutoScroll.value = false;
    } else if (distanceToBottom <= 48) {
      // 布局缩放/折叠引起内容高度或视口尺寸变化时，浏览器会钳制 scrollTop 并派发 scroll 事件；
      // 只有非布局变化导致且 scrollTop 确实向下增长时，才视为用户手动滑回底部恢复自动吸底。
      const userScrolledDown = !hadSnapshot || el.scrollTop > prevScrollTop;
      if (!layoutShrank && userScrolledDown) {
        shouldAutoScroll.value = true;
      }
    }
  };

  // 监听滚轮：向上滚动立刻切断自动吸底；向下滚动到接近底部时恢复吸底
  const handleMessagesWheel = (event: WheelEvent) => {
    if (event.deltaY < 0) {
      shouldAutoScroll.value = false;
      isProgrammaticScrolling = false;
      isNearBottom.value = false;
    } else if (event.deltaY > 0) {
      const el = getScrollElement();
      if (el) {
        const distanceToBottom = el.scrollHeight - el.scrollTop - el.clientHeight;
        if (distanceToBottom <= AUTO_SCROLL_THRESHOLD) {
          shouldAutoScroll.value = true;
          isNearBottom.value = true;
        }
      }
    }
  };

  // 监听触屏拖动：向下滑动（视口内容向上滚）立即切断自动吸底；向上滑动（视口向底部滚）且接近底部时恢复吸底
  let touchStartY = 0;
  const handleTouchStart = (event: TouchEvent) => {
    touchStartY = event.touches[0]?.clientY ?? 0;
  };
  const handleTouchMove = (event: TouchEvent) => {
    const currentY = event.touches[0]?.clientY ?? 0;
    if (currentY > touchStartY + 10) {
      // 手指下滑，查看上方历史，立刻切断吸底
      shouldAutoScroll.value = false;
      isProgrammaticScrolling = false;
      isNearBottom.value = false;
    } else if (currentY < touchStartY - 10) {
      // 手指上滑，向底部靠拢
      const el = getScrollElement();
      if (el) {
        const distanceToBottom = el.scrollHeight - el.scrollTop - el.clientHeight;
        if (distanceToBottom <= AUTO_SCROLL_THRESHOLD) {
          shouldAutoScroll.value = true;
          isNearBottom.value = true;
        }
      }
    }
  };

  const performScrollToBottom = (behavior: ScrollBehavior = 'auto') => {
    const el = getScrollElement();
    if (!el || isElementCollapsed(el)) return;

    isProgrammaticScrolling = true;
    isSmoothScrolling = behavior === 'smooth';
    if (programmaticScrollTimer !== null) {
      window.clearTimeout(programmaticScrollTimer);
      programmaticScrollTimer = null;
    }

    if (messagesContainerRef.value && 'scrollToBottom' in messagesContainerRef.value) {
      messagesContainerRef.value.scrollToBottom(behavior);
    } else {
      el.scrollTo({ top: el.scrollHeight, behavior });
    }

    isNearBottom.value = true;
    snapshotMetrics(el);

    const duration = behavior === 'smooth' ? 350 : 50;
    programmaticScrollTimer = window.setTimeout(() => {
      isProgrammaticScrolling = false;
      isSmoothScrolling = false;
      programmaticScrollTimer = null;
      updateScrollMetrics();
      // 收敛：消息列表窗口化后 scrollHeight 是「已测行 + 未测行按兜底估」算出来的，
      // 这一滚可能落不到真正的底部（实测行高替掉估算值后内容又长高一截）。
      // 吸底意图还在就补滚一次，否则视口停在半路，下一拍还会被当成用户上滑把自动吸底关掉。
      if (shouldAutoScroll.value && !isNearBottom.value) {
        performScrollToBottom('auto');
      }
    }, duration);
  };

  /** 强制滚动到底部：用户主动发消息、点击“回到底部”或切换会话时使用 */
  const scrollToBottomForce = (behavior: ScrollBehavior = 'auto') => {
    shouldAutoScroll.value = true;
    nextTick(() => {
      performScrollToBottom(behavior);
      if (scrollRafId !== null) cancelAnimationFrame(scrollRafId);
      scrollRafId = requestAnimationFrame(() => {
        scrollRafId = null;
        performScrollToBottom(behavior);
      });
    });
  };

  /**
   * 主动退出自动吸底并取消在途的吸底调度（用于搜索定位等显式跳转，防止后续帧把视口拽回底部）。
   */
  const disableAutoScroll = () => {
    shouldAutoScroll.value = false;
    isNearBottom.value = false;
    isProgrammaticScrolling = false;
    isSmoothScrolling = false;
    if (programmaticScrollTimer !== null) {
      window.clearTimeout(programmaticScrollTimer);
      programmaticScrollTimer = null;
    }
    if (scrollRafId !== null) {
      cancelAnimationFrame(scrollRafId);
      scrollRafId = null;
    }
  };

  /**
   * 会话首次载入后的落点：从底部开始（游标分页先给最新一页，上面才是历史）。
   *
   * <p><b>为什么必须单独一个入口，而不是各处直接调 {@link scrollToBottomForce}</b>：
   * 强制滚到底只保证「这一次滚下去」，下一个内容撑高帧仍由
   * {@code ResizeObserver} 按 {@code shouldAutoScroll} 决定要不要跟随。
   * 一旦这个标记在载入期间被任何一次 scroll 事件（顶部加载条展开、
   * 内容未定型时的自适应）置为 {@code false}，观察者就只更新距离不再贴底，
   * 视口会永久停在顶部 —— 表象是「进会话没落到底」，根因是跟随模式没被复位。</p>
   *
   * <p>因此这里把「复位跟随模式 + 落底」收敛成一个语义：主会话与侧栏共用同一份实现，
   * 谁都不必自己记住这两步的先后。</p>
   */
  const scrollToInitialAnchor = (behavior: ScrollBehavior = 'auto') => {
    shouldAutoScroll.value = true;
    scrollToBottomForce(behavior);
  };

  /** 条件吸底：仅在处于“自动跟随”模式时才滚动，绝不打扰用户正在查看的内容 */
  const scrollToBottomIfAuto = () => {
    if (!shouldAutoScroll.value) {
      updateScrollMetrics();
      return;
    }
    nextTick(() => {
      if (!shouldAutoScroll.value) return;
      performScrollToBottom('auto');
      if (scrollRafId !== null) cancelAnimationFrame(scrollRafId);
      scrollRafId = requestAnimationFrame(() => {
        scrollRafId = null;
        if (shouldAutoScroll.value) {
          performScrollToBottom('auto');
        }
      });
    });
  };

  const handleScrollToBottomClick = () => {
    scrollToBottomForce('smooth');
  };

  // 折叠动画在下一帧后仍会改高度，必须在绘制前继续吸底；手动上滑后只更新距离。
  const stopWatchingScrollElement = watch(getScrollElement, (el) => {
    resizeObserver?.disconnect();
    resizeObserver = null;
    hasMetricsSnapshot = false;
    if (!el || typeof ResizeObserver === 'undefined') return;
    if (!isElementCollapsed(el)) snapshotMetrics(el);
    resizeObserver = new ResizeObserver(() => {
      if (isElementCollapsed(el)) return;
      // 宽度变化不是内容增长：收起/展开侧栏、拖宽右侧面板都会在过渡动画里逐帧改列宽。
      // 这种帧里吸底会写 scrollTop 再派发 scroll 事件，把 scroll 处理里的读尺寸带进来，
      // 整棵消息树都跟着重排一次（长会话实测把动画帧耗时放大 2~3 倍）。只记住新宽度、不跟随：
      // 变宽时浏览器会把 scrollTop 钳到新的最大值，本来就还在底部；变窄后差的那几行
      // 由下一次内容增长或用户滚动收敛，不值得逐帧付重排代价。
      if (el.clientWidth !== lastClientWidth) {
        lastClientWidth = el.clientWidth;
        return;
      }
      if (shouldAutoScroll.value && !isSmoothScrolling) {
        performScrollToBottom('auto');
      } else {
        updateScrollMetrics();
      }
    });
    resizeObserver.observe(el);
    // 外层视口高度固定，内容子容器才能反映消息与折叠动画的高度变化。
    for (const child of Array.from(el.children)) {
      resizeObserver.observe(child);
    }
  }, { flush: 'post', immediate: true });

  const cleanupScroll = () => {
    stopWatchingScrollElement();
    resizeObserver?.disconnect();
    resizeObserver = null;
    if (programmaticScrollTimer !== null) {
      window.clearTimeout(programmaticScrollTimer);
      programmaticScrollTimer = null;
    }
    if (scrollRafId !== null) {
      cancelAnimationFrame(scrollRafId);
      scrollRafId = null;
    }
  };

  onBeforeUnmount(() => {
    cleanupScroll();
  });

  return {
    shouldAutoScroll,
    isNearBottom,
    getScrollElement,
    updateScrollMetrics,
    handleMessagesScroll,
    handleMessagesWheel,
    handleTouchStart,
    handleTouchMove,
    performScrollToBottom,
    scrollToBottomForce,
    scrollToInitialAnchor,
    scrollToBottomIfAuto,
    disableAutoScroll,
    handleScrollToBottomClick,
    cleanupScroll,
  };
}
