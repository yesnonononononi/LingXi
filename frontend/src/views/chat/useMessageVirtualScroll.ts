import {nextTick, onBeforeUnmount, ref, watch} from 'vue';
import type {ChatMessage} from '../../types/chat';
import {
  DEFAULT_ROW_HEIGHT_PX,
  messageSlotKeys,
  planMessageWindow,
  prependedSlotHeight,
  type MessageWindowPlan,
} from './messageWindow';

/** 距底不超过该值视为「贴底跟随」：这时交给既有的吸底链路，窗口不做锚定补偿。 */
const FOLLOW_THRESHOLD_PX = 96;
/** 连续补算上限：新渲染出的行仍没盖住视口时最多再算几轮，防止空转。 */
const MAX_FOLLOW_UP_PASSES = 6;
/** 列宽落定的判静窗口（ms）：侧栏收缩的宽度动画约 300ms，结束后静默这么久再重新量高。 */
const WIDTH_SETTLE_MS = 150;

/** 零窗口：列表为空或量不到布局时用它顶住，两端占位必须归零，否则会留下一个假的可滚高度。 */
const ZERO_PLAN: MessageWindowPlan = {start: 0, end: 0, topSpacer: 0, bottomSpacer: 0};

/** 锚点：视口顶上第一条可见槽，以及它距视口顶的距离。 */
interface SlotAnchor {
  key: string;
  top: number;
}

export interface VirtualMessageScrollOptions {
  /** 当前展示的消息序列（旧 → 新） */
  messages: () => readonly ChatMessage[];
  /** 当前会话标识：换了会话，窗口与行高表都得整份作废 */
  sessionId: () => string | number | undefined;
  /** 滚动容器：ScrollCursorLoader 的 getContainer() */
  container: () => HTMLElement | null;
  /** 渲染窗口的宿主元素：占位与消息槽都在它里面，坐标以它的顶边为原点（里面不许有 padding / 横幅） */
  list: () => HTMLElement | null;
}

/**
 * 消息列表的窗口化渲染状态机：量高、算窗口、滚动锚定。
 *
 * <p><b>为什么自己写而不引库</b>：这段要和既有两件事共用同一套坐标——{@link ScrollCursorLoader}
 * 的顶页加载、useChatScroll 的 ResizeObserver 吸底、以及消息条目插槽（SlotOutlet）。
 * 换一个外部虚拟列表会把这套链路整个顶掉重写，反而更难验证；窗口本身上限受消息数控制，
 * 算术部分已抽到 {@code messageWindow.ts} 单测。</p>
 *
 * <p><b>位置补偿只有这一个出口</b>：进入窗口化后滚动位置由本模块负责（含触顶前置插入），
 * 宿主用 {@code ready} 关掉 ScrollCursorLoader 的顶页补偿与浏览器原生滚动锚定 ——
 * 两套补偿同时改 {@code scrollTop} 就是跳屏的根因。</p>
 *
 * <p><b>拿不到布局就退回全量渲染</b>：折叠态、伪渲染器（测试夹具）里量不到像素时
 * {@code ready} 保持 false，组件按老路径整列渲染，绝不交出空白面板。</p>
 */
export function useMessageVirtualScroll(options: VirtualMessageScrollOptions) {
  /** 是否已进入窗口化：false 时组件全量渲染 */
  const ready = ref(false);
  const plan = ref<MessageWindowPlan>({...ZERO_PLAN});

  const heights = new Map<string, number>();
  let rafId: number | null = null;
  let passes = 0;
  let disposed = false;
  let observer: ResizeObserver | null = null;
  let observedList: HTMLElement | null = null;
  let observedContainer: HTMLElement | null = null;
  /** 上一轮的消息头槽键：用来识别「触顶前置插入历史」。 */
  let lastHeadKey: string | null = null;
  /** 上一次对账采到的锚点：前置插入那一拍 DOM 里已经没有原可见行，位移只能靠它算。 */
  let lastAnchor: SlotAnchor | null = null;
  /** 上一次参与测量时的列宽：宽度变化期间只记宽度、不测量不重排。 */
  let lastMeasuredWidth: number | undefined;
  let widthSettleTimer: ReturnType<typeof setTimeout> | null = null;
  /** 滚动事件计数：分清「补偿那半拍是用户自己在滚」与「浏览器钳制带来的位置变化」。 */
  let scrollEvents = 0;
  let pendingRestore: {run: () => void; at: number} | null = null;
  let restoreQueued = false;

  const renderSlots = (): HTMLElement[] => {
    const listEl = options.list();
    if (!listEl || typeof listEl.querySelectorAll !== 'function') return [];
    return Array.from(listEl.querySelectorAll<HTMLElement>('[data-message-slot]'));
  };

  const nearBottom = (el: HTMLElement): boolean =>
    el.scrollHeight - el.scrollTop - el.clientHeight <= FOLLOW_THRESHOLD_PX;

  /** 视口里第一条可见消息：量高前后都以它为锚，保持它在视口里的位置不变。 */
  const captureAnchor = (el: HTMLElement): SlotAnchor | null => {
    const viewTop = el.getBoundingClientRect().top;
    for (const node of renderSlots()) {
      const rect = node.getBoundingClientRect();
      if (rect.bottom > viewTop + 1) {
        const key = node.dataset.messageId;
        return key ? {key, top: rect.top - viewTop} : null;
      }
    }
    return null;
  };

  const restoreAnchor = (el: HTMLElement, anchor: SlotAnchor): void => {
    const node = renderSlots().find(item => item.dataset.messageId === anchor.key);
    if (!node) return;
    const delta = (node.getBoundingClientRect().top - el.getBoundingClientRect().top) - anchor.top;
    if (Math.abs(delta) > 0.5) el.scrollTop += delta;
  };

  const measure = (): void => {
    for (const node of renderSlots()) {
      const key = node.dataset.messageId;
      if (!key) continue;
      const height = node.getBoundingClientRect().height;
      if (!(height > 0)) continue;
      const previous = heights.get(key);
      if (previous !== undefined && Math.abs(previous - height) <= 0.5) continue;
      heights.set(key, height);
    }
  };

  /** 只留仍在列表里的行高：切会话 / 长跑之后旧键不能把测量表撑大，更不能混进兜底均值。 */
  const pruneHeights = (keys: readonly string[]): void => {
    const alive = new Set(keys);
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
  const applyPlan = (
    keys: readonly string[],
    fallback: number,
    viewTop: number,
    viewHeight: number,
  ): {changed: boolean; edgesMoved: boolean} => {
    const next = planMessageWindow(keys, heights, fallback, viewTop, viewTop + viewHeight);
    const current = plan.value;
    const edgesMoved = current.start !== next.start || current.end !== next.end;
    const changed = edgesMoved
      || Math.abs(current.topSpacer - next.topSpacer) > 0.5
      || Math.abs(current.bottomSpacer - next.bottomSpacer) > 0.5;
    if (changed) plan.value = next;
    return {changed, edgesMoved};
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
      // 列宽变了，屏外缓存的行高记的都是旧折行宽度下的高度，留着会让两端占位与真实高度差一大截。
      heights.clear();
      passes = 0;
      sync();
    }, WIDTH_SETTLE_MS);
  };

  /**
   * 渲染落地后再改 {@code scrollTop}。
   *
   * <p>只有「最后一次排的那份补偿」有效：同一拍里连着两次对账时，先排的补偿按旧计划算，
   * 执行等于二次补偿。用户中途自己滚过（滚动事件计数变了）也直接放弃，绝不把用户拽回去。</p>
   */
  const restoreAfterRender = (run: () => void): void => {
    pendingRestore = {run, at: scrollEvents};
    if (restoreQueued) return;
    restoreQueued = true;
    nextTick(() => {
      restoreQueued = false;
      const pending = pendingRestore;
      pendingRestore = null;
      if (!pending || disposed || pending.at !== scrollEvents) return;
      pending.run();
    });
  };

  const resetWindow = (): void => {
    plan.value = {...ZERO_PLAN};
    lastHeadKey = null;
    lastAnchor = null;
    passes = 0;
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
      resetWindow();
      return;
    }
    ready.value = true;

    const keys = messageSlotKeys(messages);
    const previousHeadKey = lastHeadKey;
    lastHeadKey = keys[0];
    // 触顶前置插入：新头键顶了进来，旧头键还能在新序列里找到，它的新下标就是插入条数。
    const prepended = previousHeadKey !== null && keys[0] !== previousHeadKey
      ? keys.indexOf(previousHeadKey)
      : -1;

    const viewTop = el.getBoundingClientRect().top - listEl.getBoundingClientRect().top;
    const scrollTopBefore = el.scrollTop;
    const sticky = nearBottom(el);
    // 前置插入那一拍，DOM 已被旧窗口切成新插入的行 —— 原可见行不在里面，锚点只能沿用上一次采的。
    const anchor = sticky ? null : (prepended > 0 ? lastAnchor : captureAnchor(el));
    if (prepended <= 0) lastAnchor = anchor;

    measure();
    pruneHeights(keys);
    const fallback = fallbackHeight();
    // 前置段还没进过视口，占位只能按兜底行高估；这一段把窗口的视口边界整体往下推，
    // 于是新窗口直接落在原可见行上，不必先渲染一份错的再纠回来。
    const shift = anchor && prepended > 0
      ? prependedSlotHeight(keys, prepended, heights, fallback)
      : 0;
    const {changed, edgesMoved} = applyPlan(keys, fallback, viewTop + shift, el.clientHeight);

    if (anchor && shift > 0) {
      const target = scrollTopBefore + shift;
      restoreAfterRender(() => {
        el.scrollTop = target;
      });
    } else if (changed) {
      if (anchor) {
        restoreAfterRender(() => restoreAnchor(el, anchor));
      } else if (sticky) {
        // 贴底时内容长高就该继续贴底：估算行高被实测替掉后 {@code scrollHeight} 会跳一截，
        // 不补这一下，视口会停在新内容的半路，下一拍还会被当成「用户上滑」关掉自动吸底。
        restoreAfterRender(() => {
          el.scrollTop = el.scrollHeight;
        });
      }
    }
    if (edgesMoved && passes < MAX_FOLLOW_UP_PASSES) {
      passes++;
      scheduleFrame();
    }
  };

  /** 滚动事件入口：每次用户滚动都把补算预算归零并立刻对账。 */
  const handleScroll = (): void => {
    scrollEvents++;
    passes = 0;
    sync();
  };

  /** 窗口与高度变化都要重算：滚动容器的可视高度变了（输入区增高、面板展开）同样是重算理由。 */
  const observeTargets = (): void => {
    const listEl = options.list();
    const container = options.container();
    if (observer && observedList === listEl && observedContainer === container) return;
    observer?.disconnect();
    observer = null;
    observedList = listEl;
    observedContainer = container;
    if (typeof ResizeObserver === 'undefined' || !listEl) return;
    observer = new ResizeObserver(() => {
      passes = 0;
      scheduleFrame();
    });
    observer.observe(listEl);
    if (container) observer.observe(container);
  };

  watch(() => options.list(), () => {
    observeTargets();
    passes = 0;
    sync();
  }, {flush: 'post', immediate: true});

  // 换会话必须同步作废窗口：晚一拍的话，新会话第一帧会拿旧窗口去切新数组
  // （切出零行 + 上万像素的旧 topSpacer，看起来就是白屏加跳屏）。
  watch(options.sessionId, () => {
    heights.clear();
    resetWindow();
  }, {flush: 'sync'});

  watch(
    () => {
      const list = options.messages();
      return [list, list.length, list[0]?.id, list[list.length - 1]?.id];
    },
    () => {
      passes = 0;
      observeTargets();
      sync();
    },
    {flush: 'post'},
  );

  onBeforeUnmount(() => {
    disposed = true;
    observer?.disconnect();
    observer = null;
    pendingRestore = null;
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
