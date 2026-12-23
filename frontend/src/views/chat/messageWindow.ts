/**
 * 消息列表窗口化（虚拟滚动）的纯几何计算：不碰 DOM、不读 store，只做可单测的算术。
 *
 * <p>输入是「消息槽键序列 + 已测行高表 + 未测行高固定兜底值 + 视口在列表坐标系里的上下边界或锚点」，
 * 输出是「该渲染哪一段 + 两端占位多高 + 新坐标系总高与解析后的视口顶边」。
 * 量高与滚动锚定由 {@code useMessageVirtualScroll} 负责，两者分开才能把容易写错的算术放进单测。</p>
 */

/** 与模板行槽底部内边距同值：行距属于行槽高度，漏掉它会让滚动映射逐行累积偏差。 */
export const MESSAGE_ROW_GAP_PX = 12;

/** 未测行的固定兜底行高（聊天里一条消息大致的高度量级）。 */
export const DEFAULT_ROW_HEIGHT_PX = 120;

/** 视口上下各多渲染的缓冲高度：滚一下就能直接看见，不必等下一帧补渲染。 */
export const DEFAULT_OVERSCAN_PX = 600;

/** 锚点：视口内第一条可见槽，以及它距视口顶边的像素偏移。 */
export interface WindowAnchor {
  key: string;
  top: number;
}

/** 一帧窗口计划：`[start, end)` 是渲染区间，两端占位保持滚动条与滚动位置不变。 */
export interface MessageWindowPlan {
  start: number;
  end: number;
  topSpacer: number;
  bottomSpacer: number;
}

/** 窗口几何计算输入。 */
export interface WindowPlanInput {
  /** 消息槽键序列（旧 → 新，与列表渲染顺序一致） */
  keys: readonly string[];
  /** 已测行高表（键为槽键，值为像素高） */
  heights: ReadonlyMap<string, number>;
  /** 未测行的兜底行高，默认 {@link DEFAULT_ROW_HEIGHT_PX} */
  fallback?: number;
  /** 滚动容器可视高度 */
  viewHeight: number;
  /** 视口顶边在旧列表坐标系里的位置（列表顶为 0；上滚会变成负值） */
  viewTop: number;
  /** 锚点：传入时按新坐标系中的锚点位置反推视口顶边，保证锚点不被切出窗口 */
  anchor?: WindowAnchor | null;
  /** 是否直接贴底切片：为 true 时以 {@code totalHeight - viewHeight} 为基准 */
  stickToBottom?: boolean;
  /** 视口上下各多渲染的缓冲高度 */
  overscan?: number;
}

/** 窗口几何计算结果。 */
export interface WindowPlanResult extends MessageWindowPlan {
  /** 新坐标系下整列内容总高（含全部行槽间距） */
  totalHeight: number;
  /** 解析到新坐标系后的视口顶边位置 */
  resolvedViewTop: number;
}

/**
 * 为重复消息 id 分配不冲突的槽键。
 */
function allocateSlotKey(id: string, taken: Set<string>): string {
  if (!taken.has(id)) {
    taken.add(id);
    return id;
  }
  let suffix = 2;
  while (taken.has(`${id}#${suffix}`)) suffix++;
  const key = `${id}#${suffix}`;
  taken.add(key);
  return key;
}

/**
 * 消息槽的渲染键（也是行高表与锚点的键）：正常就是消息 id。
 *
 * <p>聚合器给同一轮的助手气泡发稳定 id，跨页各聚合一次就会出现两条同 id 不同对象的气泡
 * （见 {@code utils/session.ts} 的键说明）；拿裸 id 当键时两行会争同一格缓存，
 * 渲染 key 重复更会让 Vue 把两行错配。这里按出现次序给重复项补后缀。</p>
 *
 * <p>传入 {@code identities} 时采用两遍分配：先保留既有对象已绑定的键，再给新对象补位，
 * 这样跨页前置插入同 id 气泡时，旧气泡的槽键与行高缓存不会漂移。</p>
 */
export function messageSlotKeys(
  messages: readonly {id: string}[],
  identities?: WeakMap<object, string>,
): string[] {
  const taken = new Set<string>();
  if (!identities) {
    return messages.map(message => allocateSlotKey(message.id, taken));
  }

  const keys = new Array<string>(messages.length);
  for (let index = 0; index < messages.length; index++) {
    const existing = identities.get(messages[index]);
    if (existing !== undefined && !taken.has(existing)) {
      keys[index] = existing;
      taken.add(existing);
    }
  }
  for (let index = 0; index < messages.length; index++) {
    if (keys[index] !== undefined) continue;
    const allocated = allocateSlotKey(messages[index].id, taken);
    identities.set(messages[index], allocated);
    keys[index] = allocated;
  }
  return keys;
}

/** 单行槽高：量到就用实测值，没量到用兜底值，两者都加上行距。 */
export function messageRowSlotHeight(
  id: string,
  heights: ReadonlyMap<string, number>,
  fallback: number,
): number {
  const measured = heights.get(id);
  return (measured !== undefined && measured > 0 ? measured : fallback) + MESSAGE_ROW_GAP_PX;
}

/**
 * 基于锚点或贴底意图在新坐标系中计算渲染窗口。
 *
 * <p>旧实现拿旧坐标系的 {@code viewTop} 直接切新 {@code offsets}，一旦锚点上方高度总和变动超过
 * {@code overscan} 就会把锚点卸载出 DOM，导致无法还原位置。这里先按 {@code stickToBottom} 或
 * {@code anchor} 把视口顶边换算到新坐标系，再切出窗口并确保锚点行落在渲染区间内。</p>
 */
export function computeWindowPlan(input: WindowPlanInput): WindowPlanResult {
  const {
    keys,
    heights,
    fallback = DEFAULT_ROW_HEIGHT_PX,
    viewHeight,
    viewTop,
    anchor = null,
    stickToBottom = false,
    overscan = DEFAULT_OVERSCAN_PX,
  } = input;
  const count = keys.length;
  if (count === 0) {
    return {start: 0, end: 0, topSpacer: 0, bottomSpacer: 0, totalHeight: 0, resolvedViewTop: 0};
  }

  const offsets = new Array<number>(count + 1);
  let totalHeight = 0;
  for (let index = 0; index < count; index++) {
    offsets[index] = totalHeight;
    totalHeight += messageRowSlotHeight(keys[index], heights, fallback);
  }
  offsets[count] = totalHeight;

  const anchorIndex = !stickToBottom && anchor ? keys.indexOf(anchor.key) : -1;
  let resolvedViewTop: number;
  if (stickToBottom) {
    resolvedViewTop = Math.max(0, totalHeight - viewHeight);
  } else if (anchorIndex >= 0 && anchor) {
    resolvedViewTop = offsets[anchorIndex] - anchor.top;
  } else {
    resolvedViewTop = viewTop;
  }

  const windowTop = resolvedViewTop - overscan;
  const windowBottom = resolvedViewTop + viewHeight + overscan;

  let start = 0;
  while (start < count - 1 && offsets[start + 1] <= windowTop) start++;
  let end = start;
  while (end < count && offsets[end] < windowBottom) end++;
  // 视口落在最后一行之下（或列表只有一行）时也要渲染至少一行，不能交白卷。
  if (end <= start) end = Math.min(count, start + 1);

  // 极端小 overscan 下也必须保住锚点行，否则下一帧无法按实测坐标还原。
  if (anchorIndex >= 0) {
    if (anchorIndex < start) start = anchorIndex;
    if (anchorIndex >= end) end = anchorIndex + 1;
  }

  return {
    start,
    end,
    topSpacer: offsets[start],
    bottomSpacer: totalHeight - offsets[end],
    totalHeight,
    resolvedViewTop,
  };
}

/**
 * 由视口上下边界推出渲染窗口（无锚点时的便捷入口）。
 *
 * @param ids      消息槽键序列（旧 → 新，与列表渲染顺序一致）
 * @param heights  已测行高表（键为槽键，值为像素高）
 * @param fallback 未测行高的兜底值
 * @param viewTop  视口顶边在列表坐标系里的位置（列表顶为 0；上滚会变成负值）
 * @param viewBottom 视口底边在同一坐标系里的位置
 * @param overscan 视口上下各多渲染的缓冲高度
 */
export function planMessageWindow(
  ids: readonly string[],
  heights: ReadonlyMap<string, number>,
  fallback: number,
  viewTop: number,
  viewBottom: number,
  overscan: number = DEFAULT_OVERSCAN_PX,
): MessageWindowPlan {
  const {start, end, topSpacer, bottomSpacer} = computeWindowPlan({
    keys: ids,
    heights,
    fallback,
    viewTop,
    viewHeight: viewBottom - viewTop,
    overscan,
  });
  return {start, end, topSpacer, bottomSpacer};
}
