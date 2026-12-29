/**
 * 通用列表窗口化（虚拟滚动）的纯几何计算：不碰 DOM、不读 store，只做可单测的算术。
 *
 * <p>消息列表（{@code ChatMessageList}）与过程详情大列表（{@code ProcessDetails}）共用这一套
 * 坐标与窗口算法，避免两套实现漂移。</p>
 */

/** 未测行的默认兜底行高（px）。 */
export const DEFAULT_VIRTUAL_ROW_HEIGHT_PX = 120;

/** 视口上下默认缓冲高度（px）：滚一下就能直接看见，不必等下一帧补渲染。 */
export const DEFAULT_VIRTUAL_OVERSCAN_PX = 600;

/** 锚点：视口内第一条可见槽，以及它距视口顶边的像素偏移。 */
export interface VirtualWindowAnchor {
  key: string;
  top: number;
}

/** 一帧窗口计划：`[start, end)` 是渲染区间，两端占位保持滚动条与滚动位置不变。 */
export interface VirtualWindowPlan {
  start: number;
  end: number;
  topSpacer: number;
  bottomSpacer: number;
}

/** 窗口几何计算输入。 */
export interface VirtualWindowInput {
  /** 行槽键序列（旧 → 新，与列表渲染顺序一致） */
  keys: readonly string[];
  /** 已测行高表（键为槽键，值为像素高，不含行距） */
  heights: ReadonlyMap<string, number>;
  /** 未测行的兜底行高，默认 {@link DEFAULT_VIRTUAL_ROW_HEIGHT_PX} */
  fallback?: number;
  /** 行槽底部间距（px），与模板行槽 paddingBottom 同值，默认 0 */
  rowGap?: number;
  /** 滚动容器可视高度 */
  viewHeight: number;
  /** 视口顶边在旧列表坐标系里的位置（列表顶为 0；上滚会变成负值） */
  viewTop: number;
  /** 锚点：传入时按新坐标系中的锚点位置反推视口顶边，保证锚点不被切出窗口 */
  anchor?: VirtualWindowAnchor | null;
  /** 是否直接贴底切片：为 true 时以 {@code totalHeight - viewHeight} 为基准 */
  stickToBottom?: boolean;
  /** 视口上下各多渲染的缓冲高度 */
  overscan?: number;
}

/** 窗口几何计算结果。 */
export interface VirtualWindowResult extends VirtualWindowPlan {
  /** 新坐标系下整列内容总高（含全部行槽间距） */
  totalHeight: number;
  /** 解析到新坐标系后的视口顶边位置 */
  resolvedViewTop: number;
}

/** 为重复键分配不冲突的槽键。 */
function allocateUniqueKey(id: string, taken: Set<string>): string {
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
 * 为列表项分配唯一且稳定的槽键（也是行高表与锚点的键）：正常就是 `getKey(item)`。
 *
 * <p>遇到同 id 的不同对象时按出现次序补后缀；传入 {@code identities} 时采用两遍分配，
 * 先保留既有对象已绑定的键，再给新对象补位，保证前置插入同 id 项时旧项槽键与行高缓存不漂移。</p>
 */
export function allocateSlotKeys<T extends object>(
  items: readonly T[],
  getKey: (item: T) => string,
  identities?: WeakMap<object, string>,
): string[] {
  const taken = new Set<string>();
  if (!identities) {
    return items.map(item => allocateUniqueKey(getKey(item), taken));
  }

  const keys = new Array<string>(items.length);
  for (let index = 0; index < items.length; index++) {
    const existing = identities.get(items[index]);
    if (existing !== undefined && !taken.has(existing)) {
      keys[index] = existing;
      taken.add(existing);
    }
  }
  for (let index = 0; index < items.length; index++) {
    if (keys[index] !== undefined) continue;
    const allocated = allocateUniqueKey(getKey(items[index]), taken);
    identities.set(items[index], allocated);
    keys[index] = allocated;
  }
  return keys;
}

/** 单行槽高：量到就用实测值，没量到用兜底值，两者都加上行距。 */
export function virtualRowSlotHeight(
  id: string,
  heights: ReadonlyMap<string, number>,
  fallback: number,
  rowGap: number = 0,
): number {
  const measured = heights.get(id);
  return (measured !== undefined && measured > 0 ? measured : fallback) + rowGap;
}

/**
 * 基于锚点或贴底意图在新坐标系中计算渲染窗口。
 */
export function computeVirtualWindowPlan(input: VirtualWindowInput): VirtualWindowResult {
  const {
    keys,
    heights,
    fallback = DEFAULT_VIRTUAL_ROW_HEIGHT_PX,
    rowGap = 0,
    viewHeight,
    viewTop,
    anchor = null,
    stickToBottom = false,
    overscan = DEFAULT_VIRTUAL_OVERSCAN_PX,
  } = input;
  const count = keys.length;
  if (count === 0) {
    return {start: 0, end: 0, topSpacer: 0, bottomSpacer: 0, totalHeight: 0, resolvedViewTop: 0};
  }

  const offsets = new Array<number>(count + 1);
  let totalHeight = 0;
  for (let index = 0; index < count; index++) {
    offsets[index] = totalHeight;
    totalHeight += virtualRowSlotHeight(keys[index], heights, fallback, rowGap);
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
