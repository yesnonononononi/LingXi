import {computed, ref, watch, type Ref} from 'vue';

export interface StreamingHeightFloorOptions {
  /** 需要保持最小高度底线的容器元素（通常为流式 Markdown 外层容器）。 */
  target: Ref<HTMLElement | undefined | null>;
  /** 是否处于需要保护的流式渲染阶段；为 false 时立即释放底线并断开观察。 */
  active: () => boolean;
}

/**
 * 流式渲染单调最小高度底线。
 *
 * <p>仅在流式输出且存在可见内容期间生效：避免 Markdown 语法闭合（链接、表格、标题、公式）
 * 或渐进淡入节点回收引起的 1~2 行瞬时回缩，把外层滚动容器的 {@code scrollTop} 向下钳制、
 * 触发整片消息轻微塌陷抖动。流式结束、内容清空或列宽变化时立即释放，不留底部空白。</p>
 *
 * <p><b>状态生命周期</b>：
 * {@code floorHeight} 由 {@link ResizeObserver} 与活跃态首次同步置位，
 * 在 {@code active()} 变为 {@code false}、列宽变化、目标卸载或组件清理时归零；
 * 清不掉时不会阻塞滚动或交互，仅保留容器 {@code minHeight}，且会在下次宽变或流式结束时复位。</p>
 */
export function useStreamingHeightFloor(options: StreamingHeightFloorOptions) {
  const floorHeight = ref(0);
  let lastWidth = 0;
  let observer: ResizeObserver | null = null;

  const reset = (): void => {
    floorHeight.value = 0;
    lastWidth = 0;
  };

  const detach = (): void => {
    observer?.disconnect();
    observer = null;
  };

  const sync = (): void => {
    const el = options.target.value;
    if (!el || !options.active() || typeof el.getBoundingClientRect !== 'function') {
      reset();
      return;
    }
    const width = el.clientWidth;
    if (lastWidth > 0 && width > 0 && Math.abs(width - lastWidth) > 0.5) {
      floorHeight.value = 0;
      lastWidth = width;
      return;
    }
    if (width > 0) lastWidth = width;
    const height = el.getBoundingClientRect().height;
    if (height > floorHeight.value + 0.5) {
      floorHeight.value = Math.ceil(height);
    }
  };

  watch(
    [options.active, options.target],
    ([isActive, el], _prev, onCleanup) => {
      detach();
      if (!isActive || !el) {
        reset();
        return;
      }
      sync();
      if (typeof ResizeObserver !== 'undefined') {
        observer = new ResizeObserver(sync);
        observer.observe(el);
      }
      onCleanup(detach);
    },
    {flush: 'post', immediate: true},
  );

  const style = computed(() => (
    options.active() && floorHeight.value > 0
      ? {minHeight: `${floorHeight.value}px`}
      : undefined
  ));

  return {
    floorHeight,
    style,
    reset,
  };
}
