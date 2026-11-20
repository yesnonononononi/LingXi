/**
 * 活动热力图的纯计算层：只做日期排布与分档，不碰 DOM、不碰网络、不碰 i18n。
 *
 * <p>为什么单独抽出来：周历排布是整个功能里唯一「错了也看不出来」的部分——
 * 年首年尾补位错一格、闰年少一天、跨时区丢一小时，界面照样能渲染出一张挺好看的图，
 * 只是数字全错。把它压成纯函数才能用用例钉住。</p>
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

/**
 * 排出某一年的格子。
 *
 * <p>起点是 1 月 1 日所在周的周日，终点是 12 月 31 日所在周的周六。
 * 年首之前与年尾之后的格子照样生成，但标记 {@code inYear: false}——渲染层必须把它们画成
 * 「没有数据」而不是「当天 0 次」，否则用户会以为那些天自己什么都没干。</p>
 */
export function buildHeatmapLayout(year: number): HeatmapLayout {
  const firstDayMs = toUtcMs(year, 0, 1);
  const lastDayMs = toUtcMs(year, 11, 31);
  const leadingDays = new Date(firstDayMs).getUTCDay();
  const trailingDays = 6 - new Date(lastDayMs).getUTCDay();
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

/** 兜底分档：样本不足 30 天有活动时用它，避免分位数被几条数据算成荒唐阈值。 */
const FALLBACK_THRESHOLDS: readonly number[] = [1, 3, 6, 10];

/** 有活动的天数少于这个值就不值得用分位数。 */
const MIN_SAMPLE_DAYS = 30;

/**
 * 算出四个档位边界（升序、严格递增）。
 *
 * <p>为什么不用固定阈值：固定阈值会让「一次都没到过 10」的用户全年都是同一档，
 * 颜色彻底失去信息量。分位数随个人节奏自适应，但样本太少时分布没有意义，退回固定值。</p>
 *
 * <p>为什么必须强制严格递增：数据高度集中时四个分位数可能取到同一个值，
 * 那样 level 1-4 会合并成一档，等于白做四档配色。</p>
 */
export function resolveHeatmapThresholds(counts: readonly number[]): number[] {
  const positive = counts.filter((count) => count > 0).sort((left, right) => left - right);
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

/** 把次数映射到 0-4 档。0 是「无活动」，1-4 依次加深。 */
export function resolveHeatmapLevel(count: number, thresholds: readonly number[]): 0 | 1 | 2 | 3 | 4 {
  if (!Number.isFinite(count) || count <= 0) {
    return 0;
  }
  for (let index = 0; index < thresholds.length; index += 1) {
    if (count <= (thresholds[index] as number)) {
      return (index + 1) as 1 | 2 | 3 | 4;
    }
  }
  return 4;
}

/**
 * 建「日期 → 次数」索引。
 *
 * <p>371 个格子逐个去数组里 `find` 是 O(格子数 × 天数)，改成一次索引后是 O(1) 查表；
 * 更重要的是拿到 undefined 就能区分「这天没有活动」与「这天不在查询范围」，
 * 不需要再靠 count === 0 猜。</p>
 */
export function buildDayCountIndex(days: readonly { day: string; count: number }[]): ReadonlyMap<string, number> {
  const index = new Map<string, number>();
  for (const entry of days) {
    index.set(entry.day, entry.count);
  }
  return index;
}

/** 本地时区相对 UTC 的偏移（分钟，东八区 = 480）。后端按它切天，符号不能反。 */
export function resolveTzOffsetMinutes(date: Date = new Date()): number {
  return -date.getTimezoneOffset();
}

/**
 * 把分钟偏移渲染成 `UTC+8` / `UTC-5` / `UTC+5.5`。
 *
 * <p>界面必须把时区摆出来：同一份数据在不同时区切天得到的是不同的图，
 * 用户看到「今天 0 次」而实际是时区差导致的，没有这行提示就无从判断。</p>
 *
 * <p>用绝对值取小时而不是 `minutes / 60`：负偏移（西半球）除以 60 再直接拼字符串会得到
 * `UTC--5`，这类字符串一旦进了视觉基线就再也看不出是 bug。</p>
 */
export function formatTzOffsetLabel(minutes: number): string {
  if (!Number.isFinite(minutes)) {
    return 'UTC';
  }
  const sign = minutes < 0 ? '-' : '+';
  const hours = Math.abs(minutes) / 60;
  return `UTC${sign}${Number.isInteger(hours) ? hours : hours.toFixed(1)}`;
}
