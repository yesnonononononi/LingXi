import {nextTick, ref, watch, type Ref} from 'vue';

const OPEN_DURATION_MS = 180;
const CLOSE_DURATION_MS = 160;
const SLIDE_EASING = 'cubic-bezier(0.16, 1, 0.3, 1)';
const FALLBACK_BUFFER_MS = 60;

export interface SearchDrawerSlideOptions {
  /** 搜索栏逻辑开关态。 */
  isOpen: Readonly<Ref<boolean>>;
  /** 搜索栏外层容器（高度稳定的整行块）。 */
  drawerRef: Ref<HTMLElement | null>;
  /** 紧跟在搜索栏下方的滚动列表容器：同速 GPU 位移，避免逐帧修改 flex 高度触发全树重排。 */
  siblingRef: Ref<HTMLElement | null>;
  /** 展开启动后的聚焦回调（由调用方使用 preventScroll 聚焦输入框）。 */
  onFocus?: () => void;
}

/**
 * 侧栏搜索框的 GPU 合成层 FLIP 下拉过渡。
 *
 * <p><b>为什么不用 CollapseTransition 逐帧改 height</b>：搜索框正下方是带
 * {@code backdrop-filter} 与大量 SVG/Tooltip 的 {@code flex-1 overflow-y-auto} 工作区树；
 * 逐帧过渡 {@code height/padding-bottom} 会让整棵侧栏树每 16ms 经历一次完整 flex 重排与重绘，
 * 肉眼明显掉帧。改用 FLIP：布局只在起止各做一次，中间 100% 仅由 GPU 合成层插值
 * {@code transform + opacity}，结束后清理内联 transform 不留残留层叠上下文。</p>
 */
export function useSearchDrawerSlide(options: SearchDrawerSlideOptions) {
  const {isOpen, drawerRef, siblingRef, onFocus} = options;
  /** 实际挂载态：收起动画播放完再卸载 DOM，确保退出动画完整可见。 */
  const isMounted = ref(isOpen.value);

  let animSeq = 0;
  let rafId: number | null = null;
  let fallbackTimer: ReturnType<typeof setTimeout> | null = null;
  let activeEndTarget: HTMLElement | null = null;
  let activeEndHandler: ((event: TransitionEvent) => void) | null = null;

  const cancelPending = (): void => {
    if (rafId !== null) {
      cancelAnimationFrame(rafId);
      rafId = null;
    }
    if (fallbackTimer !== null) {
      clearTimeout(fallbackTimer);
      fallbackTimer = null;
    }
    if (activeEndTarget && activeEndHandler) {
      activeEndTarget.removeEventListener('transitionend', activeEndHandler);
    }
    activeEndTarget = null;
    activeEndHandler = null;
  };

  const clearElementStyles = (el: HTMLElement | null): void => {
    if (!el) return;
    el.style.transition = '';
    el.style.transform = '';
    el.style.opacity = '';
    el.style.willChange = '';
  };

  const shouldSkipMotion = (): boolean =>
    typeof window === 'undefined'
    || typeof requestAnimationFrame !== 'function'
    || Boolean(window.matchMedia?.('(prefers-reduced-motion: reduce)').matches);

  const waitTransitionEnd = (
    target: HTMLElement,
    durationMs: number,
    seq: number,
    onDone: () => void,
  ): void => {
    let settled = false;
    const finish = (): void => {
      if (settled || seq !== animSeq) return;
      settled = true;
      cancelPending();
      onDone();
    };
    const handler = (event: TransitionEvent): void => {
      if (event.target === target && event.propertyName === 'transform') {
        finish();
      }
    };
    activeEndTarget = target;
    activeEndHandler = handler;
    target.addEventListener('transitionend', handler);
    fallbackTimer = setTimeout(finish, durationMs + FALLBACK_BUFFER_MS);
  };

  watch(isOpen, async (open) => {
    const seq = ++animSeq;
    cancelPending();

    if (shouldSkipMotion()) {
      isMounted.value = open;
      await nextTick();
      if (seq !== animSeq) return;
      clearElementStyles(drawerRef.value);
      clearElementStyles(siblingRef.value);
      if (open) onFocus?.();
      return;
    }

    if (open) {
      const wasMounted = isMounted.value;
      isMounted.value = true;
      await nextTick();
      if (seq !== animSeq) return;

      const drawer = drawerRef.value;
      const sibling = siblingRef.value;
      if (!drawer) {
        onFocus?.();
        return;
      }
      const height = drawer.offsetHeight;
      if (height <= 0) {
        clearElementStyles(drawer);
        clearElementStyles(sibling);
        onFocus?.();
        return;
      }

      if (!wasMounted) {
        drawer.style.transition = 'none';
        drawer.style.transform = `translateY(-${height}px)`;
        drawer.style.opacity = '0';
        drawer.style.willChange = 'transform, opacity';
        if (sibling) {
          sibling.style.transition = 'none';
          sibling.style.transform = `translateY(-${height}px)`;
          sibling.style.willChange = 'transform';
        }
        // 单次布局提交：把初始偏移锁进首帧，之后整段过渡零重排。
        void drawer.offsetHeight;
      }

      rafId = requestAnimationFrame(() => {
        rafId = null;
        if (seq !== animSeq) return;
        drawer.style.willChange = 'transform, opacity';
        drawer.style.transition = `transform ${OPEN_DURATION_MS}ms ${SLIDE_EASING}, opacity 160ms ease`;
        drawer.style.transform = 'translateY(0)';
        drawer.style.opacity = '1';
        if (sibling) {
          sibling.style.willChange = 'transform';
          sibling.style.transition = `transform ${OPEN_DURATION_MS}ms ${SLIDE_EASING}`;
          sibling.style.transform = 'translateY(0)';
        }
        waitTransitionEnd(drawer, OPEN_DURATION_MS, seq, () => {
          clearElementStyles(drawerRef.value);
          clearElementStyles(siblingRef.value);
          // 动画落定后再聚焦输入框：避免 WebView2 下新建 input 触发 IME/TSF 焦点切换抢占首帧导致掉帧。
          onFocus?.();
        });
      });
      return;
    }

    // 收起分支：保持挂载跑完 GPU 上滑，结束后同帧卸载并复位列表 transform（零跳动）。
    if (!isMounted.value) return;
    const drawer = drawerRef.value;
    const sibling = siblingRef.value;
    const height = drawer?.offsetHeight ?? 0;
    if (!drawer || height <= 0) {
      isMounted.value = false;
      await nextTick();
      clearElementStyles(sibling);
      return;
    }

    drawer.style.willChange = 'transform, opacity';
    drawer.style.transition = `transform ${CLOSE_DURATION_MS}ms ${SLIDE_EASING}, opacity 130ms ease`;
    drawer.style.transform = `translateY(-${height}px)`;
    drawer.style.opacity = '0';
    if (sibling) {
      sibling.style.willChange = 'transform';
      sibling.style.transition = `transform ${CLOSE_DURATION_MS}ms ${SLIDE_EASING}`;
      sibling.style.transform = `translateY(-${height}px)`;
    }

    waitTransitionEnd(drawer, CLOSE_DURATION_MS, seq, async () => {
      isMounted.value = false;
      await nextTick();
      if (seq !== animSeq) return;
      if (sibling) {
        sibling.style.transition = 'none';
        sibling.style.transform = '';
        sibling.style.willChange = '';
        void sibling.offsetHeight;
        sibling.style.transition = '';
      }
    });
  });

  const dispose = (): void => {
    animSeq++;
    cancelPending();
    clearElementStyles(drawerRef.value);
    clearElementStyles(siblingRef.value);
  };

  return {
    isMounted,
    dispose,
  };
}
