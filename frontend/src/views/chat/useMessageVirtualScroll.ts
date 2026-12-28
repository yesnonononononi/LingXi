import {computed, nextTick, onBeforeUnmount, ref, watch} from 'vue';
import type {ChatMessage} from '../../types/chat';
import {
  DEFAULT_ROW_HEIGHT_PX,
  computeWindowPlan,
  messageSlotKeys,
  type MessageWindowPlan,
  type WindowAnchor,
} from './messageWindow';

/** 未传入宿主跟随意图时，仅当距底不超过该容差才视为贴底跟随（避免短页或轻度上翻被强拉到底）。 */
const FALLBACK_STICKY_TOLERANCE_PX = 2;
/** 连续补算上限：窗口持续变化时最多再算几轮，防止亚像素震荡空转。 */
const MAX_FOLLOW_UP_PASSES = 6;
/** 列宽落定的判静窗口（ms）：侧栏收缩的宽度动画约 300ms，结束后静默这么久再重新量高。 */
const WIDTH_SETTLE_MS = 150;

/** 零窗口：列表为空或量不到布局时用它顶住，两端占位必须归零，否则会留下一个假的可滚高度。 */
const ZERO_PLAN: MessageWindowPlan = {start: 0, end: 0, topSpacer: 0, bottomSpacer: 0};

export interface VirtualMessageScrollOptions {
  /** 当前展示的消息序列（旧 → 新） */
  messages: () => readonly ChatMessage[];
  /** 当前会话标识：换了会话，窗口与行高表都得整份作废 */
  sessionId: () => string | number | undefined;
  /** 滚动容器：ScrollCursorLoader 的 getContainer() */
  container: () => HTMLElement | null;
  /** 渲染窗口的宿主元素：占位与消息槽都在它里面，坐标以它的顶边为原点（里面不许有 padding / 横幅） */
  list: () => HTMLElement | null;
  /** 列表被骨架屏或错误态遮蔽时为 true：暂停测量与窗口计算，退出后立即对账 */
  suspended?: () => boolean;
  /** 宿主自动吸底跟随意图（如 useChatScroll.shouldAutoScroll）；返回 undefined 时退化为距底阈值判断 */
  followBottom?: () => boolean | undefined;
}

/**
 * 消息列表的窗口化渲染状态机：量高、算窗口、滚动锚定。
 *
 * <p><b>为什么自己写而不引库</b>：这段要和既有两件事共用同一套坐标——{@link ScrollCursorLoader}
 * 的顶页加载、useChatScroll 的 ResizeObserver 吸底、以及消息条目插槽（SlotOutlet）。
 * 换一个外部虚拟列表会把这套链路整个顶掉重写，反而更难验证；算术部分已抽到
 * {@code messageWindow.ts} 单测。</p>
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

  /** 对象引用到稳定槽键的映射：跨页前置插入同 id 气泡时保持既有行键与行高缓存不变。 */
  const slotIdentities = new WeakMap<ChatMessage, string>();
  const slotKeys = computed(() => messageSlotKeys(options.messages(), slotIdentities));

  const heights = new Map<string, number>();
  let rafId: number | null = null;
  let passes = 0;
  let disposed = false;
  let observer: ResizeObserver | null = null;
  let observedList: HTMLElement | null = null;
  let observedContainer: HTMLElement | null = null;
  /** 上一轮的首条消息对象引用与槽键：优先按引用识别前置插入，免疫同 id 气泡。 */
  let lastHeadMessage: ChatMessage | null = null;
  let lastHeadKey: string | null = null;
  /** 上一次对账采到的锚点：前置插入那一拍 DOM 里可能没有原可见行，位置对齐依赖它。 */
  let lastAnchor: WindowAnchor | null = null;
  /** 上一次参与测量时的列宽：宽度变化期间只记宽度、不测量不重排。 */
  let lastMeasuredWidth: number | undefined;
  let widthSettleTimer: ReturnType<typeof setTimeout> | null = null;
  /** 真实用户滚动计数：区分用户中途滚动与自身补偿写入引发的 scroll 事件。 */
  let userScrollSeq = 0;
  /**
   * 自身写入 scrollTop 后的读回值，用来识别紧随其后的自身 scroll 事件。
   * 谁置位：writeScrollTop 实际改变 el.scrollTop 后写入。
   * 谁清除：下一次 handleScroll、resetWindow 或 onBeforeUnmount。
   * 清不掉会怎样：下次真实滚动与旧值相差超过 1px 时自动判为非自身滚动并清除，不会锁死。
   */
  let lastWrittenScrollTop: number | null = null;
  let pendingRestore: {run: () => void; at: number} | null = null;
  let restoreQueued = false;

  const renderSlots = (): HTMLElement[] => {
    const listEl = options.list();
    if (!listEl || typeof listEl.querySelectorAll !== 'function') return [];
    return Array.from(listEl.querySelectorAll<HTMLElement>('[data-message-slot]'));
  };

  const nearBottom = (el: HTMLElement): boolean =>
    el.scrollHeight - el.scrollTop - el.clientHeight <= FALLBACK_STICKY_TOLERANCE_PX;

  const shouldStickToBottom = (el: HTMLElement, prepended: number): boolean => {
    if (prepended > 0) return false;
    const hostFollow = options.followBottom?.();
    return hostFollow !== undefined ? hostFollow : nearBottom(el);
  };

  const writeScrollTop = (el: HTMLElement, target: number): void => {
    if (Math.abs(target - el.scrollTop) <= 0.5) return;
    const before = el.scrollTop;
    el.scrollTop = target;
    if (Math.abs(el.scrollTop - before) > 0.5) {
      lastWrittenScrollTop = el.scrollTop;
    }
  };

  /** 视口里第一条与视口相交的可见消息：忽略完全在视口上方或下方占位外的远处节点。 */
  const captureAnchor = (el: HTMLElement, slots: readonly HTMLElement[]): WindowAnchor | null => {
    const elRect = el.getBoundingClientRect();
    for (const node of slots) {
      const rect = node.getBoundingClientRect();
      if (rect.bottom <= elRect.top + 1) continue;
      if (rect.top >= elRect.bottom) break;
      const key = node.dataset.messageId;
      return key ? {key, top: rect.top - elRect.top} : null;
    }
    return null;
  };

  const restoreAnchor = (
    el: HTMLElement,
    listEl: HTMLElement,
    anchor: WindowAnchor,
    resolvedViewTop: number,
  ): void => {
    const node = renderSlots().find(item => item.dataset.messageId === anchor.key);
    const elRect = el.getBoundingClientRect();
    if (node) {
      const delta = (node.getBoundingClientRect().top - elRect.top) - anchor.top;
      if (Math.abs(delta) > 0.5) writeScrollTop(el, el.scrollTop + delta);
      return;
    }
    // 极端情况下锚点节点未能落在 DOM 中，退回新旧坐标系视口差。
    const currentViewTop = elRect.top - listEl.getBoundingClientRect().top;
    const delta = resolvedViewTop - currentViewTop;
    if (Math.abs(delta) > 0.5) writeScrollTop(el, el.scrollTop + delta);
  };

  const measure = (slots: readonly HTMLElement[]): string[] => {
    const changedKeys: string[] = [];
    for (const node of slots) {
      const key = node.dataset.messageId;
      if (!key) continue;
      const height = node.getBoundingClientRect().height;
      if (!(height > 0)) continue;
      const previous = heights.get(key);
      if (previous !== undefined && Math.abs(previous - height) <= 0.5) continue;
      heights.set(key, height);
      changedKeys.push(key);
    }
    return changedKeys;
  };

  /** 只留仍在列表里的行高：切会话 / 长跑之后旧键不能把测量表撑大。 */
  const pruneHeights = (keys: readonly string[]): void => {
    if (heights.size === 0) return;
    const alive = new Set(keys);
    for (const key of heights.keys()) {
      if (!alive.has(key)) heights.delete(key);
    }
  };

  const applyPlan = (next: MessageWindowPlan): {changed: boolean; edgesMoved: boolean} => {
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
   * 执行等于二次补偿。用户中途真实滚过（用户滚动计数变了）也直接放弃，绝不把用户拽回去。</p>
   */
  const restoreAfterRender = (run: () => void): void => {
    pendingRestore = {run, at: userScrollSeq};
    if (restoreQueued) return;
    restoreQueued = true;
    nextTick(() => {
      restoreQueued = false;
      const pending = pendingRestore;
      pendingRestore = null;
      if (!pending || disposed || pending.at !== userScrollSeq) return;
      pending.run();
    });
  };

  const resetWindow = (): void => {
    plan.value = {...ZERO_PLAN};
    lastHeadMessage = null;
    lastHeadKey = null;
    lastAnchor = null;
    lastWrittenScrollTop = null;
    passes = 0;
  };

  const detectPrepended = (messages: readonly ChatMessage[], keys: readonly string[]): number => {
    if (lastHeadMessage !== null) {
      const byRef = messages.indexOf(lastHeadMessage);
      if (byRef > 0) return byRef;
      if (byRef === 0) return 0;
    }
    if (lastHeadKey !== null && keys[0] !== lastHeadKey) {
      return keys.indexOf(lastHeadKey);
    }
    return -1;
  };

  /** 一次完整对账：量高 → 按新坐标系锚定或贴底算窗口 → 补渲染 → 还原位置。 */
  const sync = (fromUserScroll = false): void => {
    if (disposed || options.suspended?.()) return;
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

    const keys = slotKeys.value;
    const prepended = detectPrepended(messages, keys);
    lastHeadMessage = messages[0];
    lastHeadKey = keys[0];

    const slots = renderSlots();
    const viewTop = el.getBoundingClientRect().top - listEl.getBoundingClientRect().top;
    // 用户主动滚动只用来更新可见窗口，绝不触发贴底回拉（否则已结束正文区贴底轻滑会被强行回正）。
    const sticky = !fromUserScroll && shouldStickToBottom(el, prepended);
    // 前置插入与非用户滚动（如 ResizeObserver 触发）沿用既有锚点：
    // 上方已挂载行异步撑高会先推偏 DOM，若此时重采锚点会把偏移后的位置当成新基线覆盖掉。
    let anchor: WindowAnchor | null;
    if (sticky) {
      anchor = null;
      lastAnchor = null;
    } else if (prepended > 0) {
      anchor = lastAnchor ?? {key: keys[prepended], top: 0};
      lastAnchor = anchor;
    } else if (fromUserScroll || !lastAnchor || !keys.includes(lastAnchor.key)) {
      anchor = captureAnchor(el, slots);
      lastAnchor = anchor;
    } else {
      anchor = lastAnchor;
    }

    const resizedKeys = measure(slots);
    let aboveAnchorResized = false;
    if (anchor && resizedKeys.length > 0) {
      const anchorIndex = keys.indexOf(anchor.key);
      if (anchorIndex > 0) {
        aboveAnchorResized = resizedKeys.some(key => {
          const index = keys.indexOf(key);
          return index >= 0 && index < anchorIndex;
        });
      }
    }

    const result = computeWindowPlan({
      keys,
      heights,
      fallback: DEFAULT_ROW_HEIGHT_PX,
      viewHeight: el.clientHeight,
      viewTop,
      anchor,
      stickToBottom: sticky,
    });
    const {changed, edgesMoved} = applyPlan({
      start: result.start,
      end: result.end,
      topSpacer: result.topSpacer,
      bottomSpacer: result.bottomSpacer,
    });

    if (sticky) {
      const notAtBottom = el.scrollHeight - el.scrollTop - el.clientHeight > 1;
      const hasHostFollow = options.followBottom?.() === true;
      // 仅在窗口计划发生变动，或宿主明确处于自动跟随意图且未贴底时才拉到底；
      // 退化到 nearBottom 阈值兜底时，距底 <= 96px 但用户停在顶部/中段（如短页）不得被强行弹回最底。
      if (changed || (hasHostFollow && notAtBottom)) {
        restoreAfterRender(() => writeScrollTop(el, el.scrollHeight));
      }
    } else if (anchor && (changed || prepended > 0 || aboveAnchorResized)) {
      const resolvedViewTop = result.resolvedViewTop;
      restoreAfterRender(() => restoreAnchor(el, listEl, anchor, resolvedViewTop));
    }

    if (!changed) {
      passes = 0;
    } else if (edgesMoved && passes < MAX_FOLLOW_UP_PASSES) {
      passes++;
      scheduleFrame();
    }
  };

  /**
   * 滚动事件入口。
   *
   * @returns true 表示本次 scroll 事件由自身补偿写入触发，调用方无需再向宿主冒泡
   */
  const handleScroll = (): boolean => {
    const el = options.container();
    const isSelfScroll = el !== null
      && lastWrittenScrollTop !== null
      && Math.abs(el.scrollTop - lastWrittenScrollTop) <= 1;
    lastWrittenScrollTop = null;
    if (isSelfScroll) return true;

    userScrollSeq++;
    passes = 0;
    sync(true);
    return false;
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
      // 不重置 passes：防止 sync 改高度触发 ResizeObserver 绕过补算上限。
      if (passes < MAX_FOLLOW_UP_PASSES) scheduleFrame();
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

  watch(slotKeys, (keys) => {
    pruneHeights(keys);
    passes = 0;
    observeTargets();
    sync();
  }, {flush: 'post'});

  watch(() => Boolean(options.suspended?.()), (isSuspended) => {
    if (!isSuspended) {
      passes = 0;
      observeTargets();
      sync();
    }
  }, {flush: 'post'});

  onBeforeUnmount(() => {
    disposed = true;
    observer?.disconnect();
    observer = null;
    pendingRestore = null;
    lastWrittenScrollTop = null;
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

  /**
   * 程序吸底入口：经 {@link writeScrollTop} 写入并记录 {@code lastWrittenScrollTop}，
   * 避免紧随其后的原生 {@code scroll} 事件被 {@link handleScroll} 误判为用户滚动、
   * 走入 {@code sync(true)} + {@code restoreAnchor} 把视口往回拽导致流式下沉抖动。
   */
  const scrollToBottom = (): void => {
    const el = options.container();
    if (!el) return;
    lastAnchor = null;
    const before = el.scrollTop;
    writeScrollTop(el, el.scrollHeight);
    if (Math.abs(el.scrollTop - before) > 0.5) {
      passes = 0;
      scheduleFrame();
    }
  };

  /**
   * 精准滚动到指定消息（按 {@code serverMessageId} 或本地 {@code id} 定位）。
   *
   * <p>窗口化模式下走两拍收敛：第一拍以目标槽为锚点切出必然包含它的窗口并按估算坐标落位，
   * 渲染挂载后第二拍读取真实 DOM 矩形并对齐到视口中上部（约 25% 处），避免未测行高导致偏移。</p>
   */
  const scrollToMessage = (targetMessageId: string): boolean => {
    if (!targetMessageId || disposed) return false;
    const el = options.container();
    const listEl = options.list();
    if (!el || !listEl) return false;

    const messages = options.messages();
    const targetIndex = messages.findIndex(
      m => String(m.serverMessageId ?? '') === targetMessageId || String(m.id) === targetMessageId,
    );
    if (targetIndex < 0) return false;

    const keys = slotKeys.value;
    const targetKey = keys[targetIndex];
    if (!targetKey) return false;

    const targetViewportTop = Math.round(el.clientHeight * 0.25);

    const alignMountedNode = (): boolean => {
      const node = renderSlots().find(item => item.dataset.messageId === targetKey);
      if (!node) return false;
      const delta = (node.getBoundingClientRect().top - el.getBoundingClientRect().top) - targetViewportTop;
      if (Math.abs(delta) > 0.5) {
        writeScrollTop(el, Math.max(0, el.scrollTop + delta));
      }
      return true;
    };

    if (!ready.value) {
      return alignMountedNode();
    }

    const anchor: WindowAnchor = {key: targetKey, top: targetViewportTop};
    const result = computeWindowPlan({
      keys,
      heights,
      fallback: DEFAULT_ROW_HEIGHT_PX,
      viewHeight: el.clientHeight,
      viewTop: 0,
      anchor,
      stickToBottom: false,
    });
    lastAnchor = anchor;
    applyPlan({
      start: result.start,
      end: result.end,
      topSpacer: result.topSpacer,
      bottomSpacer: result.bottomSpacer,
    });

    const listOriginTop = listEl.getBoundingClientRect().top - el.getBoundingClientRect().top + el.scrollTop;
    const estimatedScrollTop = Math.max(0, listOriginTop + result.resolvedViewTop);
    writeScrollTop(el, estimatedScrollTop);

    restoreAfterRender(() => {
      const mountedSlots = renderSlots();
      measure(mountedSlots);
      alignMountedNode();
      // 测量后若上方占位因行高变化产生微差，再补一拍对齐目标节点。
      nextTick(() => {
        if (disposed) return;
        measure(renderSlots());
        alignMountedNode();
      });
    });
    return true;
  };

  return {ready, plan, slotKeys, sync, handleScroll, scrollToBottom, scrollToMessage};
}
