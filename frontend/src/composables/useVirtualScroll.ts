import {computed, nextTick, onBeforeUnmount, ref, watch} from 'vue';
import {
  DEFAULT_VIRTUAL_OVERSCAN_PX,
  DEFAULT_VIRTUAL_ROW_HEIGHT_PX,
  allocateSlotKeys,
  computeVirtualWindowPlan,
  type VirtualWindowAnchor,
  type VirtualWindowPlan,
} from '../utils/virtualWindow';

/** 未传入宿主跟随意图时，仅当距底不超过该容差才视为贴底跟随（避免短页或轻度上翻被强拉到底）。 */
const FALLBACK_STICKY_TOLERANCE_PX = 2;
/** 连续补算上限：窗口持续变化时最多再算几轮，防止亚像素震荡空转。 */
const MAX_FOLLOW_UP_PASSES = 6;
/** 列宽落定的判静窗口（ms）：侧栏收缩的宽度动画约 300ms，结束后静默这么久再重新量高。 */
const WIDTH_SETTLE_MS = 150;

/** 零窗口：列表为空或量不到布局时用它顶住，两端占位必须归零，否则会留下一个假的可滚高度。 */
const ZERO_PLAN: VirtualWindowPlan = {start: 0, end: 0, topSpacer: 0, bottomSpacer: 0};

export interface VirtualListEntry<T> {
  item: T;
  index: number;
  key: string;
}

export interface VirtualScrollOptions<T extends object> {
  /** 当前展示的条目序列（旧 → 新） */
  items: () => readonly T[];
  /** 提取每条记录的业务键 */
  getKey: (item: T) => string;
  /** 列表作用域标识（如 sessionId）：变化时整份窗口与行高缓存同步作废 */
  resetKey?: () => string | number | undefined;
  /** 滚动容器元素 */
  container: () => HTMLElement | null;
  /** 渲染窗口的宿主元素：占位与行槽都在它里面，坐标以它的顶边为原点 */
  list: () => HTMLElement | null;
  /** 列表被骨架屏或错误态遮蔽时为 true：暂停测量与窗口计算，退出后立即对账 */
  suspended?: () => boolean;
  /** 宿主自动吸底跟随意图；返回 undefined 时退化为距底阈值判断 */
  followBottom?: () => boolean | undefined;
  /** 行槽底部间距（px），与模板行槽 paddingBottom 同值，默认 0 */
  rowGap?: number;
  /** 未测行的固定兜底行高（px），默认 {@link DEFAULT_VIRTUAL_ROW_HEIGHT_PX} */
  fallbackRowHeight?: number;
  /** 视口上下缓冲高度（px），默认 {@link DEFAULT_VIRTUAL_OVERSCAN_PX} */
  overscan?: number;
  /**
   * 启用虚拟化的最小条目数（默认 0，即始终启用）。
   * 小于该阈值时 `ready` 保持 false，组件走常规直出渲染，避免小列表引入额外包裹层与测量开销。
   */
  minVirtualizeCount?: number;
  /**
   * 初始视口高度兜底值（px）。
   * 传入时：当条目数达到 {@link minVirtualizeCount} 且容器尚未完成首次排版（如折叠动画首帧 `clientHeight === 0`），
   * 先按该高度同步切片，避免首帧全量挂载全部 N 个条目造成掉帧。
   */
  initialViewHeight?: number;
  /** 行槽 DOM 查询属性名，默认 `data-virtual-slot` */
  slotAttr?: string;
  /** 行槽键属性名，默认 `data-virtual-key` */
  keyAttr?: string;
  /** 行槽键对应的 dataset 字段名，默认 `virtualKey` */
  datasetKey?: string;
}

/**
 * 通用虚拟滚动状态机：量高、算窗口、滚动锚定与按索引定位。
 *
 * <p>消息列表（{@code useMessageVirtualScroll}）与公共组件（{@code VirtualList.vue}）均基于本
 * composable，保证全站只有一套窗口算术、行高缓存与滚动补偿逻辑。</p>
 */
export function useVirtualScroll<T extends object>(options: VirtualScrollOptions<T>) {
  const rowGap = options.rowGap ?? 0;
  const fallbackRowHeight = options.fallbackRowHeight ?? DEFAULT_VIRTUAL_ROW_HEIGHT_PX;
  const overscan = options.overscan ?? DEFAULT_VIRTUAL_OVERSCAN_PX;
  const minVirtualizeCount = Math.max(0, options.minVirtualizeCount ?? 0);
  const initialViewHeight = options.initialViewHeight ?? 0;
  const slotAttr = options.slotAttr ?? 'data-virtual-slot';
  const keyAttr = options.keyAttr ?? 'data-virtual-key';
  const datasetKey = options.datasetKey ?? 'virtualKey';

  /** 是否已进入窗口化：false 时组件全量渲染 */
  const ready = ref(false);
  const plan = ref<VirtualWindowPlan>({...ZERO_PLAN});

  /** 对象引用到稳定槽键的映射：前置插入同 id 项时保持既有行键与行高缓存不变。 */
  const slotIdentities = new WeakMap<T, string>();
  const slotKeys = computed(() => allocateSlotKeys(options.items(), options.getKey, slotIdentities));

  const heights = new Map<string, number>();
  let rafId: number | null = null;
  let passes = 0;
  let disposed = false;
  let observer: ResizeObserver | null = null;
  let observedList: HTMLElement | null = null;
  let observedContainer: HTMLElement | null = null;
  let lastHeadItem: T | null = null;
  let lastHeadKey: string | null = null;
  let lastAnchor: VirtualWindowAnchor | null = null;
  let lastMeasuredWidth: number | undefined;
  let widthSettleTimer: ReturnType<typeof setTimeout> | null = null;
  let userScrollSeq = 0;
  let lastWrittenScrollTop: number | null = null;
  /**
   * 上次观测到的滚动容器内容总高：用于识别贴底跟随期间因内容略微回缩引起的浏览器 scrollTop 钳制。
   * 置位：`writeScrollTop`、`sync`、`handleScroll`；清除：`resetWindow` 与组件卸载。
   * 清不掉时仅影响首次高度比较，不会阻塞或吞掉用户主动上滑（受 `nearBottom` 与 `followBottom` 双重约束）。
   */
  let lastScrollHeight: number | null = null;
  let pendingRestore: {run: () => void; at: number} | null = null;
  let restoreQueued = false;

  const readNodeKey = (node: HTMLElement): string | undefined => {
    const fromDataset = node.dataset?.[datasetKey];
    if (fromDataset) return fromDataset;
    return node.getAttribute?.(keyAttr) ?? undefined;
  };

  const renderSlots = (): HTMLElement[] => {
    const listEl = options.list();
    if (!listEl || typeof listEl.querySelectorAll !== 'function') return [];
    return Array.from(listEl.querySelectorAll<HTMLElement>(`[${slotAttr}]`));
  };

  const nearBottom = (el: HTMLElement): boolean =>
    el.scrollHeight - el.scrollTop - el.clientHeight <= FALLBACK_STICKY_TOLERANCE_PX;

  const shouldStickToBottom = (el: HTMLElement, prepended: number): boolean => {
    if (prepended > 0) return false;
    const hostFollow = options.followBottom?.();
    return hostFollow !== undefined ? hostFollow : nearBottom(el);
  };

  const writeScrollTop = (el: HTMLElement, target: number): void => {
    lastScrollHeight = el.scrollHeight;
    if (Math.abs(target - el.scrollTop) <= 0.5) return;
    const before = el.scrollTop;
    el.scrollTop = target;
    if (Math.abs(el.scrollTop - before) > 0.5) {
      lastWrittenScrollTop = el.scrollTop;
    }
  };

  const captureAnchor = (el: HTMLElement, slots: readonly HTMLElement[]): VirtualWindowAnchor | null => {
    const elRect = el.getBoundingClientRect();
    for (const node of slots) {
      const rect = node.getBoundingClientRect();
      if (rect.bottom <= elRect.top + 1) continue;
      if (rect.top >= elRect.bottom) break;
      const key = readNodeKey(node);
      return key ? {key, top: rect.top - elRect.top} : null;
    }
    return null;
  };

  const restoreAnchor = (
    el: HTMLElement,
    listEl: HTMLElement,
    anchor: VirtualWindowAnchor,
    resolvedViewTop: number,
  ): void => {
    const node = renderSlots().find(item => readNodeKey(item) === anchor.key);
    const elRect = el.getBoundingClientRect();
    if (node) {
      const delta = (node.getBoundingClientRect().top - elRect.top) - anchor.top;
      if (Math.abs(delta) > 0.5) writeScrollTop(el, el.scrollTop + delta);
      return;
    }
    const currentViewTop = elRect.top - listEl.getBoundingClientRect().top;
    const delta = resolvedViewTop - currentViewTop;
    if (Math.abs(delta) > 0.5) writeScrollTop(el, el.scrollTop + delta);
  };

  interface MeasuredResize {
    key: string;
    delta: number;
    hadPrevious: boolean;
  }

  const measure = (slots: readonly HTMLElement[]): MeasuredResize[] => {
    const changes: MeasuredResize[] = [];
    for (const node of slots) {
      const key = readNodeKey(node);
      if (!key) continue;
      const height = node.getBoundingClientRect().height;
      if (!(height > 0)) continue;
      const previous = heights.get(key);
      if (previous !== undefined && Math.abs(previous - height) <= 0.5) continue;
      heights.set(key, height);
      changes.push({
        key,
        delta: previous !== undefined ? height - previous : 0,
        hadPrevious: previous !== undefined,
      });
    }
    return changes;
  };

  const pruneHeights = (keys: readonly string[]): void => {
    if (heights.size === 0) return;
    const alive = new Set(keys);
    for (const key of heights.keys()) {
      if (!alive.has(key)) heights.delete(key);
    }
  };

  const applyPlan = (next: VirtualWindowPlan): {changed: boolean; edgesMoved: boolean} => {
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
      heights.clear();
      passes = 0;
      sync();
    }, WIDTH_SETTLE_MS);
  };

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
    lastHeadItem = null;
    lastHeadKey = null;
    lastAnchor = null;
    lastWrittenScrollTop = null;
    lastScrollHeight = null;
    passes = 0;
  };

  /**
   * 达到阈值且配置了初始视口高度时，在容器尚未完成首帧排版前先按估算视口切片，
   * 防止折叠展开首帧把大列表全部 N 行一次性挂载进 DOM。
   */
  const seedInitialWindowIfEligible = (): boolean => {
    if (!(initialViewHeight > 0)) return false;
    const items = options.items();
    if (items.length === 0 || (minVirtualizeCount > 0 && items.length < minVirtualizeCount)) {
      return false;
    }
    const keys = slotKeys.value;
    const stick = options.followBottom?.() === true;
    const seeded = computeVirtualWindowPlan({
      keys,
      heights,
      fallback: fallbackRowHeight,
      rowGap,
      viewHeight: initialViewHeight,
      viewTop: 0,
      stickToBottom: stick,
      overscan,
    });
    ready.value = true;
    applyPlan({
      start: seeded.start,
      end: seeded.end,
      topSpacer: seeded.topSpacer,
      bottomSpacer: seeded.bottomSpacer,
    });
    return true;
  };

  // setup 同步首帧预切片：大列表首次展开时不挂载全部行。
  seedInitialWindowIfEligible();

  const detectPrepended = (items: readonly T[], keys: readonly string[]): number => {
    if (lastHeadItem !== null) {
      const byRef = items.indexOf(lastHeadItem);
      if (byRef > 0) return byRef;
      if (byRef === 0) return 0;
    }
    if (lastHeadKey !== null && keys[0] !== lastHeadKey) {
      return keys.indexOf(lastHeadKey);
    }
    return -1;
  };

  const sync = (fromUserScroll = false): void => {
    if (disposed || options.suspended?.()) return;
    const items = options.items();
    if (minVirtualizeCount > 0 && items.length < minVirtualizeCount) {
      ready.value = false;
      resetWindow();
      return;
    }
    const el = options.container();
    const listEl = options.list();
    if (!el || !listEl || el.clientHeight <= 0 || typeof el.getBoundingClientRect !== 'function') {
      if (seedInitialWindowIfEligible()) return;
      ready.value = false;
      return;
    }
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
    if (items.length === 0) {
      ready.value = true;
      resetWindow();
      return;
    }
    ready.value = true;

    const keys = slotKeys.value;
    const prepended = detectPrepended(items, keys);
    lastHeadItem = items[0];
    lastHeadKey = keys[0];

    let slots = renderSlots();
    const prevScrollHeight = lastScrollHeight;
    const currentScrollHeight = el.scrollHeight;
    const sticky = !fromUserScroll && shouldStickToBottom(el, prepended);
    if (sticky && prevScrollHeight !== null && currentScrollHeight < prevScrollHeight - 0.5 && nearBottom(el)) {
      // 内容略微回缩且浏览器已将 scrollTop 钳制到新底边；若 sync 早于原生 scroll 到达，
      // 须预先登记已钳制的 scrollTop，避免紧随其后的原生 scroll 被误判为用户滚动。
      lastWrittenScrollTop = el.scrollTop;
    }
    lastScrollHeight = currentScrollHeight;

    const resized = measure(slots);
    const prevAnchor = !sticky && prepended <= 0 ? lastAnchor : null;
    if (fromUserScroll && prevAnchor && resized.length > 0) {
      const prevAnchorIndex = keys.indexOf(prevAnchor.key);
      if (prevAnchorIndex > 0) {
        let abovePrevDelta = 0;
        for (const item of resized) {
          const index = keys.indexOf(item.key);
          if (index >= 0 && index < prevAnchorIndex && item.hadPrevious) {
            abovePrevDelta += item.delta;
          }
        }
        // 用户连续滚动且原生 scroll 抢在 ResizeObserver 之前到达时，旧锚点上方已测行的异步增高/回缩
        // 已经把下方所有槽顶偏了 abovePrevDelta（甚至可能把增高行本身顶进视口顶部）。
        // 先同步回写 scrollTop 抵消这部分非用户位移，再抓新锚点，保证只保留用户真实滚动量。
        if (Math.abs(abovePrevDelta) > 0.5) {
          writeScrollTop(el, el.scrollTop + abovePrevDelta);
          slots = renderSlots();
        }
      }
    }

    const viewTop = el.getBoundingClientRect().top - listEl.getBoundingClientRect().top;
    let anchor: VirtualWindowAnchor | null;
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

    let aboveAnchorResized = false;
    if (anchor && resized.length > 0) {
      const anchorIndex = keys.indexOf(anchor.key);
      if (anchorIndex > 0) {
        aboveAnchorResized = resized.some(item => {
          const index = keys.indexOf(item.key);
          return index >= 0 && index < anchorIndex;
        });
      }
    }

    const result = computeVirtualWindowPlan({
      keys,
      heights,
      fallback: fallbackRowHeight,
      rowGap,
      viewHeight: el.clientHeight,
      viewTop,
      anchor,
      stickToBottom: sticky,
      overscan,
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
      if (changed) {
        restoreAfterRender(() => {
          writeScrollTop(el, el.scrollHeight);
          measure(renderSlots());
        });
      } else if (hasHostFollow && notAtBottom) {
        writeScrollTop(el, el.scrollHeight);
      }
    } else if (anchor && (changed || prepended > 0 || aboveAnchorResized)) {
      const resolvedViewTop = result.resolvedViewTop;
      const targetAnchor = anchor;
      if (changed) {
        restoreAfterRender(() => {
          restoreAnchor(el, listEl, targetAnchor, resolvedViewTop);
          measure(renderSlots());
        });
      } else {
        // 窗口区间与占位未变动，无需等待 Vue 补丁；在当前帧绘制前同步写回 scrollTop，
        // 防止 ResizeObserver / 原生 scroll 与下一帧 rAF 之间露出一帧错位闪烁。
        restoreAnchor(el, listEl, targetAnchor, resolvedViewTop);
      }
    }

    if (!changed) {
      passes = 0;
    } else if (edgesMoved && passes < MAX_FOLLOW_UP_PASSES) {
      passes++;
      scheduleFrame();
    }
  };

  const handleScroll = (): boolean => {
    const el = options.container();
    const prevScrollHeight = lastScrollHeight;
    if (el) lastScrollHeight = el.scrollHeight;
    const isSelfScroll = el !== null
      && lastWrittenScrollTop !== null
      && Math.abs(el.scrollTop - lastWrittenScrollTop) <= 1;
    lastWrittenScrollTop = null;
    if (isSelfScroll) return true;

    // 吸底跟随期间，内容高度略微回缩会让浏览器同步向下钳制 scrollTop 并派发原生 scroll；
    // 此时仍停在新底边，不是用户主动上滑，须维持贴底同步并拦截冒泡，避免宿主误断吸底。
    const isBottomShrinkClamp = el !== null
      && options.followBottom?.() === true
      && prevScrollHeight !== null
      && el.scrollHeight < prevScrollHeight - 0.5
      && nearBottom(el);
    if (isBottomShrinkClamp) {
      passes = 0;
      sync(false);
      return true;
    }

    userScrollSeq++;
    passes = 0;
    sync(true);
    return false;
  };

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
      // ResizeObserver 回调运行在布局后、当前帧绘制前；直接同步对账可在首帧绘制前把
      // 锚点上方异步增高/回缩的 scrollTop 差值补齐，避免拖到下一帧 rAF 闪出一帧错位画面。
      if (passes < MAX_FOLLOW_UP_PASSES) sync();
    });
    observer.observe(listEl);
    if (container) observer.observe(container);
  };

  watch(() => [options.list(), options.container()] as const, () => {
    observeTargets();
    passes = 0;
    sync();
  }, {flush: 'post', immediate: true});

  if (options.resetKey) {
    watch(options.resetKey, () => {
      heights.clear();
      resetWindow();
    }, {flush: 'sync'});
  }

  // 同作用域列表插入/重排（如在末条助手气泡前插入补充要求、前置加载历史）：
  // 必须在组件渲染前（flush: 'pre'）同步更新渲染窗口，否则渲染帧仍按旧 [start, end) 切片，
  // 会把后移的既有行暂时切出窗口导致组件实例卸载重建、丢失展开/折叠等本地状态。
  // 首次建立窗口或切换 resetKey 后（lastHeadKey === null）DOM 尚未清理或挂载，交由 post 阶段对齐。
  watch(slotKeys, (keys) => {
    pruneHeights(keys);
    passes = 0;
    if (lastHeadKey !== null) {
      observeTargets();
      sync();
    }
  }, {flush: 'pre'});

  watch(slotKeys, () => {
    if (lastHeadKey === null) {
      passes = 0;
      observeTargets();
      sync();
    }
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
    lastScrollHeight = null;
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

  const scrollToBottom = (): void => {
    const el = options.container();
    if (!el) return;
    lastAnchor = null;
    const before = el.scrollTop;
    const currentHeight = el.scrollHeight;
    const shrankAtBottom = lastScrollHeight !== null
      && currentHeight < lastScrollHeight - 0.5
      && nearBottom(el);
    writeScrollTop(el, currentHeight);
    if (Math.abs(el.scrollTop - before) > 0.5) {
      passes = 0;
      scheduleFrame();
    } else if (shrankAtBottom) {
      // 内容回缩时浏览器已先钳制 scrollTop 并排队原生 scroll，此时写入 scrollHeight 无位移，
      // 须登记当前已钳制的位置，避免随后到达的原生 scroll 被 handleScroll 误判为用户滚动。
      lastWrittenScrollTop = el.scrollTop;
    }
  };

  const scrollToIndex = (targetIndex: number, viewportRatio = 0.25): boolean => {
    if (targetIndex < 0 || disposed) return false;
    const el = options.container();
    const listEl = options.list();
    if (!el || !listEl) return false;

    const keys = slotKeys.value;
    const targetKey = keys[targetIndex];
    if (!targetKey) return false;

    const targetViewportTop = Math.round(el.clientHeight * viewportRatio);

    const alignMountedNode = (): boolean => {
      const node = renderSlots().find(item => readNodeKey(item) === targetKey);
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

    const anchor: VirtualWindowAnchor = {key: targetKey, top: targetViewportTop};
    const result = computeVirtualWindowPlan({
      keys,
      heights,
      fallback: fallbackRowHeight,
      rowGap,
      viewHeight: el.clientHeight,
      viewTop: 0,
      anchor,
      stickToBottom: false,
      overscan,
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
      nextTick(() => {
        if (disposed) return;
        measure(renderSlots());
        alignMountedNode();
      });
    });
    return true;
  };

  const visibleEntries = computed<VirtualListEntry<T>[]>(() => {
    const items = options.items();
    const keys = slotKeys.value;
    if (!ready.value) {
      return items.map((item, index) => ({item, index, key: keys[index]}));
    }
    const start = Math.min(Math.max(plan.value.start, 0), items.length);
    const end = Math.min(Math.max(plan.value.end, start), items.length);
    return items.slice(start, end).map((item, offset) => ({
      item,
      index: start + offset,
      key: keys[start + offset],
    }));
  });

  return {
    ready,
    plan,
    slotKeys,
    visibleEntries,
    sync,
    handleScroll,
    scrollToBottom,
    scrollToIndex,
  };
}
