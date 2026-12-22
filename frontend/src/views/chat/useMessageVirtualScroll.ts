import {nextTick, onBeforeUnmount, ref, watch} from 'vue';
import type {ChatMessage} from '../../types/chat';
import {
  DEFAULT_ROW_HEIGHT_PX,
  planMessageWindow,
  type MessageWindowPlan,
} from './messageWindow';

/** 距底不超过该值视为「贴底跟随」：这时交给既有的吸底链路，窗口不做锚定补偿。 */
const FOLLOW_THRESHOLD_PX = 96;
/** 连续补算上限：新渲染出的行仍没盖住视口时最多再算几轮，防止空转。 */
const MAX_FOLLOW_UP_PASSES = 6;
/** 列宽落定的判静窗口（ms）：侧栏收缩的宽度动画约 300ms，结束后静默这么久再重新量高。 */
const WIDTH_SETTLE_MS = 150;

export interface VirtualMessageScrollOptions {
  /** 当前展示的消息序列（旧 → 新） */
  messages: () => readonly ChatMessage[];
  /** 滚动容器：ScrollCursorLoader 的 getContainer() */
  container: () => HTMLElement | null;
  /** 渲染窗口的宿主元素：占位与消息槽都在它里面，坐标以它的顶边为原点 */
  list: () => HTMLElement | null;
}

/**
 * 消息列表的窗口化渲染状态机：量高、算窗口、滚动锚定。
 *
 * <p><b>为什么自己写而不引库</b>：这段要和既有三件事共用同一套坐标——{@link ScrollCursorLoader}
 * 的顶页补偿（beforePrepend/afterPrepend）、useChatScroll 的 ResizeObserver 吸底、
 * 以及消息条目插槽（SlotOutlet）。换一个外部虚拟列表会把这套链路整个顶掉重写，
 * 反而更难验证；窗口本身上限受消息数控制，算术部分已抽到 {@code messageWindow.ts} 单测。</p>
 *
 * <p><b>拿不到布局就退回全量渲染</b>：折叠态、伪渲染器（测试夹具）里量不到像素时
 * {@code ready} 保持 false，组件按老路径整列渲染，绝不交出空白面板。</p>
 */
export function useMessageVirtualScroll(options: VirtualMessageScrollOptions) {
  /** 是否已进入窗口化：false 时组件全量渲染 */
  const ready = ref(false);
  const plan = ref<MessageWindowPlan>({start: 0, end: 0, topSpacer: 0, bottomSpacer: 0});

  const heights = new Map<string, number>();
  let rafId: number | null = null;
  let passes = 0;
  let disposed = false;
  let observedList: HTMLElement | null = null;
  let observer: ResizeObserver | null = null;
  /** 上一轮的消息头 id：用来识别「触顶前置插入历史」，那一轮不做锚定补偿。 */
  let lastHeadId: string | null = null;
  /** 上一次参与测量时的列宽：宽度变化期间只记宽度、不测量不重排。 */
  let lastMeasuredWidth: number | undefined;
  let widthSettleTimer: ReturnType<typeof setTimeout> | null = null;

  const renderSlots = (): HTMLElement[] => {
    const listEl = options.list();
    if (!listEl || typeof listEl.querySelectorAll !== 'function') return [];
    return Array.from(listEl.querySelectorAll<HTMLElement>('[data-message-slot]'));
  };

  const nearBottom = (el: HTMLElement): boolean =>
    el.scrollHeight - el.scrollTop - el.clientHeight <= FOLLOW_THRESHOLD_PX;

  /** 视口里第一条可见消息：量高前后都以它为锚，保持它在视口里的位置不变。 */
  const captureAnchor = (el: HTMLElement): {id: string; top: number} | null => {
    const viewTop = el.getBoundingClientRect().top;
    for (const node of renderSlots()) {
      const rect = node.getBoundingClientRect();
      if (rect.bottom > viewTop + 1) {
        const id = node.dataset.messageId;
        return id ? {id, top: rect.top - viewTop} : null;
      }
    }
    return null;
  };

  const restoreAnchor = (el: HTMLElement, anchor: {id: string; top: number}): void => {
    const node = renderSlots().find(item => item.dataset.messageId === anchor.id);
    if (!node) return;
    const delta = (node.getBoundingClientRect().top - el.getBoundingClientRect().top) - anchor.top;
    if (Math.abs(delta) > 0.5) el.scrollTop += delta;
  };

  const measure = (): void => {
    for (const node of renderSlots()) {
      const id = node.dataset.messageId;
      if (!id) continue;
      const height = node.getBoundingClientRect().height;
      if (!(height > 0)) continue;
      const previous = heights.get(id);
      if (previous !== undefined && Math.abs(previous - height) <= 0.5) continue;
      heights.set(id, height);
    }
  };

  /** 只留仍在列表里的行高：会话切换/长跑之后旧 id 不能把测量表撑大。 */
  const pruneHeights = (messages: readonly ChatMessage[]): void => {
    if (heights.size <= messages.length) return;
    const alive = new Set(messages.map(message => message.id));
    for (const key of heights.keys()) {
      if (!alive.has(key)) heights.delete(key);
    }
  };

  const fallbackHeight = (): number => {
    if (heights.size === 0) return DEFAULT_ROW_HEIGHT_PX;
    let total = 0;
    for (const value of heights.values()) total += value;
    return total / heights.size;
  };

  /** @returns 渲染区间是否发生变化（变了就要再算一轮，补齐覆盖视口所需的行） */
  const applyPlan = (el: HTMLElement, listEl: HTMLElement, messages: readonly ChatMessage[]): boolean => {
    const viewTop = el.getBoundingClientRect().top - listEl.getBoundingClientRect().top;
    const viewBottom = viewTop + el.clientHeight;
    const ids = messages.map(message => message.id);
    const next = planMessageWindow(ids, heights, fallbackHeight(), viewTop, viewBottom);
    const current = plan.value;
    const edgesMoved = current.start !== next.start || current.end !== next.end;
    const changed = edgesMoved
      || Math.abs(current.topSpacer - next.topSpacer) > 0.5
      || Math.abs(current.bottomSpacer - next.bottomSpacer) > 0.5;
    if (changed) plan.value = next;
    return edgesMoved;
  };

  const scheduleFrame = (): void => {
    if (rafId !== null || disposed) return;
    const run = () => {
      rafId = null;
      sync();
    };
    rafId = typeof requestAnimationFrame === 'function'
      ? requestAnimationFrame(run)
      : setTimeout(run, 16) as unknown as number;
  };

  const scheduleWidthSettle = (): void => {
    if (widthSettleTimer !== null) clearTimeout(widthSettleTimer);
    widthSettleTimer = setTimeout(() => {
      widthSettleTimer = null;
      passes = 0;
      sync();
    }, WIDTH_SETTLE_MS);
  };

  /** 一次完整对账：量高 → 算窗口 → 补渲染 → 还原锚点。 */
  const sync = (): void => {
    if (disposed) return;
    const el = options.container();
    const listEl = options.list();
    if (!el || !listEl || el.clientHeight <= 0 || typeof el.getBoundingClientRect !== 'function') {
      ready.value = false;
      return;
    }
    // 列宽变化（侧栏 w-0↔w-64 的 300ms 过渡、拖宽面板）会让每一行重新折行：
    // 这些帧里量高与改窗口都是白忙，还给浏览器叠一层强制重排。只记新宽度，落定后再量。
    const width = listEl.clientWidth;
    if (width > 0) {
      if (lastMeasuredWidth === undefined) {
        lastMeasuredWidth = width;
      } else if (width !== lastMeasuredWidth) {
        lastMeasuredWidth = width;
        scheduleWidthSettle();
        return;
      }
    }
    const messages = options.messages();
    if (messages.length === 0) {
      ready.value = true;
      plan.value = {start: 0, end: 0, topSpacer: 0, bottomSpacer: 0};
      lastHeadId = null;
      return;
    }
    ready.value = true;
    const headId = messages[0].id;
    // 触顶前置插入：位置由 beforePrepend/afterPrepend 负责，这里不再叠加第二次补偿。
    const prepended = lastHeadId !== null && headId !== lastHeadId
      && messages.some(message => message.id === lastHeadId);
    lastHeadId = headId;
    const anchor = nearBottom(el) || prepended ? null : captureAnchor(el);
    measure();
    pruneHeights(messages);
    const edgesMoved = applyPlan(el, listEl, messages);
    if (anchor) {
      const captured = anchor;
      nextTick(() => restoreAnchor(el, captured));
    }
    if (edgesMoved && passes < MAX_FOLLOW_UP_PASSES) {
      passes++;
      scheduleFrame();
    }
  };

  /** 滚动事件入口：每次用户滚动都把补算预算归零并立刻对账。 */
  const handleScroll = (): void => {
    passes = 0;
    sync();
  };

  const observeList = (): void => {
    const listEl = options.list();
    if (observer && observedList === listEl) return;
    observer?.disconnect();
    observer = null;
    observedList = listEl;
    if (typeof ResizeObserver === 'undefined' || !listEl) return;
    observer = new ResizeObserver(() => {
      passes = 0;
      scheduleFrame();
    });
    observer.observe(listEl);
  };

  watch(() => options.list(), () => {
    observeList();
    passes = 0;
    sync();
  }, {flush: 'post', immediate: true});

  watch(options.messages, () => {
    passes = 0;
    nextTick(() => {
      observeList();
      sync();
    });
  }, {flush: 'post'});

  onBeforeUnmount(() => {
    disposed = true;
    observer?.disconnect();
    observer = null;
    if (widthSettleTimer !== null) {
      clearTimeout(widthSettleTimer);
      widthSettleTimer = null;
    }
    if (rafId !== null) {
      if (typeof cancelAnimationFrame === 'function') cancelAnimationFrame(rafId);
      else clearTimeout(rafId as unknown as ReturnType<typeof setTimeout>);
      rafId = null;
    }
    heights.clear();
  });

  return {ready, plan, sync, handleScroll};
}
