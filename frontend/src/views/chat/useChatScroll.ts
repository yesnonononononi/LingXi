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
    if (!el) return;
    const distanceToBottom = el.scrollHeight - el.scrollTop - el.clientHeight;
    isNearBottom.value = distanceToBottom <= AUTO_SCROLL_THRESHOLD;
  };

  const handleMessagesScroll = (event: Event) => {
    const el = (event.target as HTMLElement) || getScrollElement();
    if (!el) return;

    const distanceToBottom = el.scrollHeight - el.scrollTop - el.clientHeight;
    isNearBottom.value = distanceToBottom <= AUTO_SCROLL_THRESHOLD;

    // 如果处于代码触发的平滑滚动期间，不修改用户意图标记
    if (isProgrammaticScrolling) return;

    // 用户主动向上滑动，超过阈值则暂停自动吸底
    if (distanceToBottom > AUTO_SCROLL_THRESHOLD) {
      shouldAutoScroll.value = false;
    } else if (distanceToBottom <= 48) {
      // 用户手动滑回最底部附近，恢复自动吸底
      shouldAutoScroll.value = true;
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
    if (!el) return;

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

    const duration = behavior === 'smooth' ? 350 : 50;
    programmaticScrollTimer = window.setTimeout(() => {
      isProgrammaticScrolling = false;
      isSmoothScrolling = false;
      programmaticScrollTimer = null;
      updateScrollMetrics();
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

  // 每个被观察目标上一次的高度。宽度变化（侧栏开合、面板拖拽）不改变「是否在底部」，
  // 却会让下面的回调在动画期间每帧跑一次读 scrollHeight → 写 scrollTop 的往返。
  const observedHeights = new Map<Element, number>();

  /** 只有高度真的变了才算「布局变化」；首次通知（无历史值）按变化处理，保证挂载当帧吸底。 */
  const hasHeightChanged = (entries: ResizeObserverEntry[]): boolean => {
    let changed = false;
    for (const entry of entries) {
      const height = Math.round(entry.contentRect.height);
      if (observedHeights.get(entry.target) !== height) changed = true;
      observedHeights.set(entry.target, height);
    }
    return changed;
  };

  // 折叠动画在下一帧后仍会改高度，必须在绘制前继续吸底；手动上滑后只更新距离。
  const stopWatchingScrollElement = watch(getScrollElement, (el) => {
    resizeObserver?.disconnect();
    resizeObserver = null;
    observedHeights.clear();
    if (!el || typeof ResizeObserver === 'undefined') return;
    resizeObserver = new ResizeObserver((entries) => {
      // 拿不到条目（极简替身）时无从判断宽高，退回旧行为：宁可多吸一次底，也不能丢跟随。
      if (entries.length > 0 && !hasHeightChanged(entries)) return;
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
    scrollToBottomIfAuto,
    handleScrollToBottomClick,
    cleanupScroll,
  };
}
