/**
 * 活动热力图的纯计算层：只做日期排布与分档，不碰 DOM、不碰网络、不碰 i18n。
 *
 * <p>为什么单独抽出来：周历排布是整个功能里唯一「错了也看不出来」的部分——
 * 年首年尾补位错一格、闰年少一天，界面照样能渲染出一张挺好看的图，
 * 只是数字全错。把它压成纯函数才能用用例钉住。</p>
 *
 * <p><b>这里没有时区</b>：热力图的切天发生在后端结算时（按本机时区把每个轮次归到
 * {@code stat_day}），前端拿到的已是本地日字符串。曾经那对
 * `resolveTzOffsetMinutes` / `formatTzOffsetLabel` 只服务于「前端传时区给后端切天」，
 * 口径改到账本之后它们的存在只会让人以为这里还有个时区参数可调。</p>
 */

/** 一个格子。`day` 为 ISO 日（yyyy-MM-dd），`inYear` 为 false 表示这是年首/年尾的补位格。 */
export interface HeatmapCell {
  day: string;
  inYear: boolean;
  column: number;
  /** 0 = 周日，6 = 周六（与 GitHub 一致，周一在前的话月份标签会对不上）。 */
  row: number;
}

/** 顶部月份标签：落在哪一列。 */
export interface HeatmapMonthLabel {
  column: number;
  /** 1-12 */
  month: number;
}

export interface HeatmapLayout {
  /** 按列组织：weeks[column][row]，每列恒定 7 格。 */
  weeks: HeatmapCell[][];
  months: HeatmapMonthLabel[];
  columnCount: number;
}

const MS_PER_DAY = 86_400_000;

/**
 * 日历年最坏是 54 列：闰年且 1 月 1 日在周六时，首尾补位加起来正好 378 天。
 *
 * <p>GitHub 用的是滚动 52 周视图，不会撞到这种情况；我们按日历年排就必须容纳 54 列。
 * 这里不做「截到 53 列」——那会把 1 月 1 日那一格直接丢掉，数据看不见比多一列难看得多。</p>
 */
const MAX_COLUMNS = 54;

/** 两个月份标签至少间隔 3 列，否则文字会叠在一起。 */
const MONTH_LABEL_MIN_GAP = 3;

const MS_PER_COLUMN = MS_PER_DAY * 7;

/** 用 UTC 毫秒做日期，避免本地 Date 在 DST 地区丢/重一小时导致整列错位。 */
const toIsoDay = (ms: number): string => new Date(ms).toISOString().slice(0, 10);

const toUtcMs = (year: number, monthIndex: number, day: number): number => Date.UTC(year, monthIndex, day);

export type HeatmapWeekStart = 'MONDAY' | 'SUNDAY';

/**
 * 排出某一年的格子。
 *
 * <p>默认按周日为行首（与历史用例兼容）；传入 {@code 'MONDAY'} 时按周一为行首（0=周一，6=周日）。
 * 年首之前与年尾之后的格子照样生成，但标记 {@code inYear: false}——渲染层必须把它们画成
 * 「没有数据」而不是「当天 0 用量」。</p>
 */
export function buildHeatmapLayout(year: number, weekStartsOn: HeatmapWeekStart = 'SUNDAY'): HeatmapLayout {
  const firstDayMs = toUtcMs(year, 0, 1);
  const lastDayMs = toUtcMs(year, 11, 31);
  const firstDayOfWeek = new Date(firstDayMs).getUTCDay();
  const lastDayOfWeek = new Date(lastDayMs).getUTCDay();
  const leadingDays = weekStartsOn === 'MONDAY' ? (firstDayOfWeek + 6) % 7 : firstDayOfWeek;
  const lastRow = weekStartsOn === 'MONDAY' ? (lastDayOfWeek + 6) % 7 : lastDayOfWeek;
  const trailingDays = 6 - lastRow;
  const gridStartMs = firstDayMs - leadingDays * MS_PER_DAY;

  const totalCells = leadingDays + (lastDayMs - firstDayMs) / MS_PER_DAY + 1 + trailingDays;
  const columnCount = Math.ceil(totalCells / 7);
  if (columnCount > MAX_COLUMNS) {
    // 数学上不该出现；真出现说明日期推算写错了，宁可当场暴露，也不要悄悄排出一张错图。
    throw new Error(`热力图列数超出上限: ${columnCount}`);
  }

  const weeks: HeatmapCell[][] = [];
  for (let column = 0; column < columnCount; column += 1) {
    const cells: HeatmapCell[] = [];
    for (let row = 0; row < 7; row += 1) {
      const day = toIsoDay(gridStartMs + column * MS_PER_COLUMN + row * MS_PER_DAY);
      cells.push({day, inYear: day.startsWith(`${year}-`), column, row});
    }
    weeks.push(cells);
  }

  return {weeks, months: resolveMonthLabels(weeks, year), columnCount};
}

/** 月份标签只在该月 1 日所在列生成，且与上一个标签拉开距离，避免首尾月份文字重叠。 */
function resolveMonthLabels(weeks: HeatmapCell[][], year: number): HeatmapMonthLabel[] {
  const columnByDay = new Map<string, number>();
  for (const cells of weeks) {
    for (const cell of cells) {
      if (cell.inYear) {
        columnByDay.set(cell.day, cell.column);
      }
    }
  }

  const labels: HeatmapMonthLabel[] = [];
  for (let month = 1; month <= 12; month += 1) {
    // 年份取入参而不是网格首日的年份：年首补位格属于上一年，
    // 拿它拼出来的日期（如 2025-01-01）在本年里根本不存在，标签会全部丢失。
    const day = `${year}-${String(month).padStart(2, '0')}-01`;
    const column = columnByDay.get(day);
    if (column === undefined) {
      continue;
    }
    const previous = labels[labels.length - 1];
    if (previous && column - previous.column < MONTH_LABEL_MIN_GAP) {
      continue;
    }
    labels.push({column, month});
  }
  return labels;
}

/**
 * 兜底分档：样本不足 30 天时用它，避免分位数被几条数据算成荒唐阈值。
 *
 * <p>数值按 Token 量级取（一轮对话动辄几万 token）：500 万 ≈ 十几个来回的常规对话，
 * 1 亿 ≈ 一整天的重度使用。原先那组 `[1, 3, 6, 10]` 是「提问次数」量级，
 * 拿到 Token 口径下会让全年只剩最浅一档——量级换了，兜底也得跟着换，
 * 否则「分档自适应」在样本少的用户身上等于没做。</p>
 */
const FALLBACK_THRESHOLDS: readonly number[] = [5_000_000, 10_000_000, 50_000_000, 100_000_000];

/** 有实际用量的天数少于这个值就不值得用分位数。 */
const MIN_SAMPLE_DAYS = 30;

/**
 * 算出四个档位边界（升序、严格递增）。
 *
 * <p>为什么不用固定阈值：固定阈值会让「一次都没到过某档」的用户全年都是同一色，
 * 颜色彻底失去信息量。分位数随个人节奏自适应，但样本太少时分布没有意义，退回固定值。</p>
 *
 * <p>为什么必须强制严格递增：数据高度集中时四个分位数可能取到同一个值，
 * 那样 level 1-4 会合并成一档，等于白做四档配色。</p>
 */
export function resolveHeatmapThresholds(values: readonly number[]): number[] {
  const positive = values.filter((value) => value > 0).sort((left, right) => left - right);
  if (positive.length < MIN_SAMPLE_DAYS) {
    return [...FALLBACK_THRESHOLDS];
  }

  const pick = (percentile: number): number => {
    const index = Math.min(positive.length - 1, Math.floor(percentile * (positive.length - 1)));
    return positive[index] as number;
  };

  const thresholds: number[] = [];
  let previous = 0;
  for (const raw of [pick(0.25), pick(0.55), pick(0.75), pick(0.9)]) {
    const next = Math.max(Math.max(1, raw), previous + 1);
    thresholds.push(next);
    previous = next;
  }
  return thresholds;
}

/** 把单日用量映射到 0-4 档。0 是「没有用量」，1-4 依次加深。 */
export function resolveHeatmapLevel(value: number, thresholds: readonly number[]): 0 | 1 | 2 | 3 | 4 {
  if (!Number.isFinite(value) || value <= 0) {
    return 0;
  }
  for (let index = 0; index < thresholds.length; index += 1) {
    if (value <= (thresholds[index] as number)) {
      return (index + 1) as 1 | 2 | 3 | 4;
    }
  }
  return 4;
}

/**
 * 建「日期 → 单日用量」索引。
 *
 * <p>371 个格子逐个去数组里 `find` 是 O(格子数 × 天数)，改成一次索引后是 O(1) 查表；
 * 更重要的是拿到 undefined 就能区分「这天没有用量」与「这天不在查询范围」，
 * 不需要再靠 value === 0 猜。</p>
 */
export function buildDayUsageIndex(days: readonly { day: string; tokens: number }[]): ReadonlyMap<string, number> {
  const index = new Map<string, number>();
  for (const entry of days) {
    index.set(entry.day, entry.tokens);
  }
  return index;
}

/**
 * 热力图的聚合粒度。
 *
 * <p>三档都是「同一份每日数据的不同读法」，所以切换不触发请求——一年最多 366 条，
 * 前端算一遍是微秒级，为它多开一个接口参数反而会让「同一张图两个数」有机会发生。</p>
 */
export type HeatmapGranularity = 'day' | 'week' | 'cumulative';

/** 某一列（一周）在**今年窗口内**的首尾日；整列都在窗口外时返回 null。 */
export interface WeekBounds {
  first: string;
  last: string;
}

/**
 * 求某列在今年窗口内的首尾日。
 *
 * <p>年首/年尾的列会混进上一年/下一年的格子，它们不属于查询范围——
 * 直接拿 `weeks[column][0]` 当周起始日会显示成去年 12 月，用户会以为那周有数据。</p>
 *
 * @param layout 排好的周历
 * @param column 列序号
 * @returns 首尾 ISO 日；该列没有年内格子时为 null
 */
export function resolveWeekBounds(layout: HeatmapLayout, column: number): WeekBounds | null {
  const days = (layout.weeks[column] ?? []).filter((cell) => cell.inYear).map((cell) => cell.day);
  if (days.length === 0) {
    return null;
  }
  return {first: days[0] as string, last: days[days.length - 1] as string};
}

/** 一整列的合计：列内每个年内格子的用量相加。 */
function columnTotal(layout: HeatmapLayout, column: number, dayUsages: ReadonlyMap<string, number>): number {
  let total = 0;
  for (const cell of layout.weeks[column] ?? []) {
    if (cell.inYear) {
      total += dayUsages.get(cell.day) ?? 0;
    }
  }
  return total;
}

/**
 * 「每周」档：每个格子取它所在列的合计（同列同值，整列同色）。
 *
 * <p>为什么用列而不是自然周（周一到周日）：网格的一列就是一整周，跨年的那一列只算属于
 * 今年的天——用自然周去查数组会得到与画面不一致的边界。</p>
 */
export function buildWeekTotals(layout: HeatmapLayout,
                                dayUsages: ReadonlyMap<string, number>): ReadonlyMap<string, number> {
  const totals = new Map<string, number>();
  for (let column = 0; column < layout.columnCount; column += 1) {
    const total = columnTotal(layout, column, dayUsages);
    for (const cell of layout.weeks[column] ?? []) {
      if (cell.inYear) {
        totals.set(cell.day, total);
      }
    }
  }
  return totals;
}

/**
 * 「累计总量」档：每个格子取「年初 → 该列最后一天」的累计用量。
 *
 * <p>累计是按列推进的，所以同一列同值、整体单调不减——这正是它想表达的东西：
 * 越靠右越深，一眼看出总量是第几周开始陡起来的。</p>
 */
export function buildCumulativeTotals(layout: HeatmapLayout,
                                      dayUsages: ReadonlyMap<string, number>): ReadonlyMap<string, number> {
  const totals = new Map<string, number>();
  let running = 0;
  for (let column = 0; column < layout.columnCount; column += 1) {
    running += columnTotal(layout, column, dayUsages);
    for (const cell of layout.weeks[column] ?? []) {
      if (cell.inYear) {
        totals.set(cell.day, running);
      }
    }
  }
  return totals;
}

/**
 * 按档位取格子值。
 *
 * @param granularity 聚合粒度
 * @param layout      周历
 * @param dayUsages   日期 → 当天用量
 * @returns 日期 → 该档位下的取值
 */
export function resolveHeatmapValues(granularity: HeatmapGranularity,
                                     layout: HeatmapLayout,
                                     dayUsages: ReadonlyMap<string, number>): ReadonlyMap<string, number> {
  switch (granularity) {
    case 'week':
      return buildWeekTotals(layout, dayUsages);
    case 'cumulative':
      return buildCumulativeTotals(layout, dayUsages);
    default:
      return dayUsages;
  }
}

/**
 * 分档的统计样本：按「独立的格子单位」取，不直接喂整张图的所有取值。
 *
 * <p>「每周」「累计总量」两档下同列的 7 格共享一个值，直接喂整张图会让「活跃 5 周」凑出
 * 35 个样本、提前触发分位数 —— 分档阈值就变成由列数而不是分布决定。每天档本来就一天一个值，
 * 原样透传。</p>
 *
 * @param granularity 聚合粒度
 * @param layout      周历
 * @param values      当前档位下 日期 → 取值
 * @returns 用于分档的样本；每周/累计档每列一条
 */
export function resolveThresholdSamples(granularity: HeatmapGranularity,
                                       layout: HeatmapLayout,
                                       values: ReadonlyMap<string, number>): number[] {
  if (granularity === 'day') {
    return [...values.values()];
  }
  const samples: number[] = [];
  for (let column = 0; column < layout.columnCount; column += 1) {
    const cell = (layout.weeks[column] ?? []).find((item) => item.inYear);
    if (!cell) {
      continue;
    }
    samples.push(values.get(cell.day) ?? 0);
  }
  return samples;
}


