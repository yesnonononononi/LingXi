/**
 * 消息列表窗口化（虚拟滚动）的纯几何计算：不碰 DOM、不读 store，只做可单测的算术。
 *
 * <p>输入是「消息 id 序列 + 已测行高表 + 未测行高兜底值 + 视口在列表坐标系里的上下边界」，
 * 输出是「该渲染哪一段 + 两端占位多高」。量高与滚动锚定由 {@code useMessageVirtualScroll} 负责，
 * 两者分开才能把容易写错的算术放进单测。</p>
 */

/** 与模板 {@code space-y-3} 同值：行距属于行槽高度，漏掉它会让滚动映射逐行累积偏差。 */
export const MESSAGE_ROW_GAP_PX = 12;

/** 一行都没量到时用的兜底行高（聊天里一条消息大致的高度量级）。 */
export const DEFAULT_ROW_HEIGHT_PX = 120;

/** 视口上下各多渲染的缓冲高度：滚一下就能直接看见，不必等下一帧补渲染。 */
export const DEFAULT_OVERSCAN_PX = 600;

/** 一帧窗口计划：`[start, end)` 是渲染区间，两端占位保持滚动条与滚动位置不变。 */
export interface MessageWindowPlan {
  start: number;
  end: number;
  topSpacer: number;
  bottomSpacer: number;
}

/**
 * 消息槽的渲染键（也是行高表与锚点的键）：正常就是消息 id。
 *
 * <p>聚合器给同一轮的助手气泡发稳定 id，跨页各聚合一次就会出现两条同 id 不同对象的气泡
 * （见 {@code utils/session.ts} 的键说明）；拿裸 id 当键时两行会争同一格缓存，
 * 渲染 key 重复更会让 Vue 把两行错配。这里按出现次序给重复项补后缀。</p>
 */
export function messageSlotKeys(messages: readonly {id: string}[]): string[] {
  const taken = new Set<string>();
  return messages.map(message => {
    const id = message.id;
    if (!taken.has(id)) {
      taken.add(id);
      return id;
    }
    let suffix = 2;
    while (taken.has(`${id}#${suffix}`)) suffix++;
    const key = `${id}#${suffix}`;
    taken.add(key);
    return key;
  });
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
 * 触顶前置插入的那一段在模型坐标系里占的高度。
 *
 * <p>新插入的行还没进过视口、没有实测高度，占位只能按兜底行高估。这段位移直接决定
 * 滚动位置的补偿量，算错就等于把用户丢到新历史页顶部。</p>
 *
 * @param keys 新消息序列的槽键（旧 → 新，已含前置段）
 * @param count 前置段条数
 * @param heights 已测行高表
 * @param fallback 未测行高的兜底值
 */
export function prependedSlotHeight(
  keys: readonly string[],
  count: number,
  heights: ReadonlyMap<string, number>,
  fallback: number,
): number {
  let total = 0;
  for (let index = 0; index < count; index++) {
    total += messageRowSlotHeight(keys[index], heights, fallback);
  }
  return total;
}

/**
 * 由视口上下边界推出渲染窗口。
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
  const count = ids.length;
  if (count === 0) return {start: 0, end: 0, topSpacer: 0, bottomSpacer: 0};

  const offsets = new Array<number>(count + 1);
  let total = 0;
  for (let index = 0; index < count; index++) {
    offsets[index] = total;
    total += messageRowSlotHeight(ids[index], heights, fallback);
  }
  offsets[count] = total;

  const windowTop = viewTop - overscan;
  const windowBottom = viewBottom + overscan;

  let start = 0;
  while (start < count - 1 && offsets[start + 1] <= windowTop) start++;
  let end = start;
  while (end < count && offsets[end] < windowBottom) end++;
  // 视口落在最后一行之下（或列表只有一行）时也要渲染至少一行，不能交白卷。
  if (end <= start) end = Math.min(count, start + 1);

  return {
    start,
    end,
    topSpacer: offsets[start],
    bottomSpacer: total - offsets[end],
  };
}
