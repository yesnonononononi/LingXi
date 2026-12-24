import test from 'node:test';
import assert from 'node:assert/strict';
import {
    buildCumulativeTotals,
    buildDayUsageIndex,
    buildHeatmapLayout,
    buildWeekTotals,
    resolveHeatmapLevel,
    resolveHeatmapThresholds,
    resolveHeatmapValues,
    resolveThresholdSamples,
    resolveWeekBounds,
} from '../src/utils/activityHeatmap';

const daysInYear = (year: number): number => (year % 4 === 0 && (year % 100 !== 0 || year % 400 === 0) ? 366 : 365);

const inYearCells = (year: number) =>
  buildHeatmapLayout(year).weeks.flat().filter(cell => cell.inYear);

test('HM-1 每个格子列只能是 7 天，且年内的天不重不漏', () => {
  for (const year of [2024, 2025, 2026, 2027]) {
    const layout = buildHeatmapLayout(year);
    for (const cells of layout.weeks) {
      assert.equal(cells.length, 7, `${year} 年每一列必须是完整的 7 格，否则周次会错位`);
    }

    const days = inYearCells(year).map(cell => cell.day);
    assert.equal(days.length, daysInYear(year), `${year} 年应有 ${daysInYear(year)} 个年内格子`);
    assert.equal(new Set(days).size, days.length, `${year} 年出现重复日期`);
    const sorted = [...days].sort();
    assert.deepEqual(days, sorted, `${year} 年的格子必须按日期升序排列`);
    assert.equal(days[0], `${year}-01-01`, `${year} 年第一个年内格子必须是 1 月 1 日`);
    assert.equal(days[days.length - 1], `${year}-12-31`, `${year} 年最后一个年内格子必须是 12 月 31 日`);
  }
});

test('HM-2 年首年尾补位格标记为「不在年内」，渲染层才能画成无数据而不是 0 用量', () => {
  const layout = buildHeatmapLayout(2026);
  const all = layout.weeks.flat();
  const padding = all.filter(cell => !cell.inYear);

  assert.ok(padding.length > 0, '2026 年 1 月 1 日是周四，年首必须有补位格');
  for (const cell of padding) {
    assert.ok(/^(2025|2027)-/.test(cell.day), `补位格只应落在相邻年份，实际=${cell.day}`);
  }

  // 2026-01-01 是周四（row 4），所以第 0 列前 4 格是 2025 年 12 月的补位
  assert.equal(layout.weeks[0]?.[4]?.day, '2026-01-01');
  assert.equal(layout.weeks[0]?.[3]?.inYear, false, '1 月 1 日之前的格子必须标为补位');
});

test('HM-3 闰年且 1 月 1 日为周六时需要 54 列，不许截断丢掉 1 月 1 日', () => {
  // 2028-01-01 是周六，且 2028 是闰年：首尾补位合计 378 天 = 54 整列
  const layout = buildHeatmapLayout(2028);

  assert.equal(layout.columnCount, 54, '这个年份需要 54 列，硬截到 53 列会把 1 月 1 日那格丢掉');
  assert.equal(layout.weeks[0]?.[6]?.day, '2028-01-01', '1 月 1 日必须仍然落在第 0 列最后一行');
  assert.equal(inYearCells(2028).length, 366, '闰年 366 天一天都不能少');
});

test('HM-4 月份标签落在该月 1 日所在列，且相邻标签不重叠', () => {
  const layout = buildHeatmapLayout(2026);

  assert.ok(layout.months.length >= 10, `月份标签过少（${layout.months.length} 个），会让用户读不出横轴`);
  assert.equal(layout.months[0]?.month, 1, '第一个标签必须是 1 月');
  let previousColumn = -1;
  for (const label of layout.months) {
    assert.ok(label.column > previousColumn, `月份标签列必须递增，出问题的是 ${label.month} 月`);
    assert.ok(label.column - previousColumn >= 3 || previousColumn === -1, `${label.month} 月标签与上一个月挨得太近`);
    previousColumn = label.column;
  }
  const januaryCells = layout.weeks[labelToColumn(layout, 1)] as { day: string }[];
  assert.ok(januaryCells.some(cell => cell.day === '2026-01-01'),
    '1 月标签必须落在含 1 月 1 日的那一列，否则用户会读错横轴');
});

test('HM-5 分档：样本不足 30 天退回固定阈值，样本充足时四档严格递增', () => {
  // 兜底阈值按 Token 量级定：原来的 [1,3,6,10] 是「提问次数」量级，
  // 拿到 Token 口径下会让所有天都落在最浅一档，等于四档配色失效。
  assert.deepEqual(resolveHeatmapThresholds([1_000, 2_000, 3_000]),
    [5_000_000, 10_000_000, 50_000_000, 100_000_000],
    '少于 30 天有用量时分位数没有意义，必须用固定兜底');

  const spread = Array.from({length: 60}, (_, index) => (index + 1) * 100_000);
  const thresholds = resolveHeatmapThresholds(spread);
  assert.equal(thresholds.length, 4);
  for (let index = 1; index < thresholds.length; index += 1) {
    assert.ok((thresholds[index] as number) > (thresholds[index - 1] as number),
      `档位边界必须严格递增，否则四档配色会合并成同一档，实际=${JSON.stringify(thresholds)}`);
  }

  const flat = Array.from({length: 60}, () => 5_000_000);
  const flatThresholds = resolveHeatmapThresholds(flat);
  assert.deepEqual(flatThresholds, [5_000_000, 5_000_001, 5_000_002, 5_000_003],
    '数据高度集中时也要强制拉开档次');
});

test('HM-6 用量映射档位：0 是无用量，超过最高档仍是第 4 档', () => {
  const thresholds = [200_000, 1_000_000, 3_000_000, 8_000_000];
  assert.equal(resolveHeatmapLevel(0, thresholds), 0);
  assert.equal(resolveHeatmapLevel(-3, thresholds), 0, '负数是脏数据，不能落进任何有颜色的档');
  assert.equal(resolveHeatmapLevel(1, thresholds), 1);
  assert.equal(resolveHeatmapLevel(200_000, thresholds), 1, '等于边界值算下一档的起点');
  assert.equal(resolveHeatmapLevel(900_000, thresholds), 2);
  assert.equal(resolveHeatmapLevel(2_000_000, thresholds), 3);
  assert.equal(resolveHeatmapLevel(5_000_000, thresholds), 4);
  assert.equal(resolveHeatmapLevel(999_000_000, thresholds), 4, '超过最高档必须封顶在第 4 档，不能越界取色');
});

test('HM-7 日期索引：查得到就是当天用量，查不到必须是 undefined（不能返回 0）', () => {
  const index = buildDayUsageIndex([{day: '2026-03-02', tokens: 1_400_000}, {day: '2026-03-05', tokens: 300_000}]);
  assert.equal(index.get('2026-03-02'), 1_400_000);
  assert.equal(index.get('2026-03-05'), 300_000);
  assert.equal(index.get('2026-03-03'), undefined,
    '没有用量的天必须取不到值：返回 0 会让渲染层分不清「没用」与「不在查询范围」');
});

test('HM-8 每周档：同一列同值，且只累加年内格子', () => {
  const layout = buildHeatmapLayout(2026);
  const usages = buildDayUsageIndex([
    {day: '2026-01-01', tokens: 100},
    {day: '2026-01-03', tokens: 250},
    // 上一年 12 月 31 日的用量不该进入 2026 的图：那格本来就是补位格
    {day: '2025-12-31', tokens: 999},
  ]);

  const weeks = buildWeekTotals(layout, usages);
  const firstColumn = layout.weeks[0] ?? [];
  const inYear = firstColumn.filter(cell => cell.inYear).map(cell => weeks.get(cell.day));

  assert.ok(inYear.length > 0, '2026 年第 0 列必须含年内格子');
  for (const value of inYear) {
    assert.equal(value, 350, '整列同值：一周的格子在「每周」档下共享同一个合计');
  }
  const padding = firstColumn.filter(cell => !cell.inYear);
  for (const cell of padding) {
    assert.equal(weeks.get(cell.day), undefined, '补位格不该出现在每周映射里，否则会被画成有数据');
  }
});

test('HM-9 累计总量档：同一列同值且全程单调不减', () => {
  const layout = buildHeatmapLayout(2026);
  const usages = buildDayUsageIndex([
    {day: '2026-01-02', tokens: 10},
    {day: '2026-06-15', tokens: 40},
    {day: '2026-12-31', tokens: 50},
  ]);

  const cumulative = buildCumulativeTotals(layout, usages);
  const ordered = inYearCells(2026)
    .map(cell => cumulative.get(cell.day) as number)
    .filter(value => value !== undefined);

  assert.equal(ordered.length, 365, '每个年内格子都要有累计值');
  assert.equal(ordered[ordered.length - 1], 100, '年末累计必须等于全年合计');
  for (let index = 1; index < ordered.length; index += 1) {
    assert.ok((ordered[index] as number) >= (ordered[index - 1] as number),
      `累计值不允许回退，第 ${index} 格从 ${ordered[index - 1]} 退到 ${ordered[index]}`);
  }

  // 同一列共享同一累计值：累计是按列推进的，不是按天
  const firstColumn = (layout.weeks[0] ?? []).filter(cell => cell.inYear);
  const values = new Set(firstColumn.map(cell => cumulative.get(cell.day)));
  assert.equal(values.size, 1, '「累计总量」档下一列只能有一个值');
});

test('HM-10 周区间：跨年列只取年内日子，不把去年 12 月算进这一周', () => {
  const layout = buildHeatmapLayout(2026);
  const first = resolveWeekBounds(layout, 0);
  assert.ok(first, '第 0 列必须有年内日子');
  assert.equal(first.first, '2026-01-01', '周起点必须是 1 月 1 日而不是 2025-12-28');
  assert.equal(first.last, '2026-01-03', '2026-01-01 是周四，这一列到周六结束');

  const last = resolveWeekBounds(layout, layout.columnCount - 1);
  assert.ok(last);
  assert.equal(last.last, '2026-12-31', '最后一列的周终点必须卡在 12 月 31 日');
  assert.equal(resolveWeekBounds(layout, layout.columnCount), null, '越界列没有区间，不能拼出一个假周');
});

test('HM-11 档位取值：每天原样透传，每周/累计各自重组', () => {
  const layout = buildHeatmapLayout(2026);
  const usages = buildDayUsageIndex([{day: '2026-03-01', tokens: 7}]);

  assert.equal(resolveHeatmapValues('day', layout, usages), usages, '每天档必须直接复用单日索引，不复制一份');

  const weekly = resolveHeatmapValues('week', layout, usages);
  const weeklyColumn = layout.weeks.find(cells => cells.some(cell => cell.day === '2026-03-01'))?.[0]?.column;
  assert.ok(weeklyColumn !== undefined);
  const weekBounds = resolveWeekBounds(layout, weeklyColumn);
  assert.ok(weekBounds);
  assert.equal(weekly.get(weekBounds.first), 7, '每周档下整列都是这一列的合计');

  const cumulative = resolveHeatmapValues('cumulative', layout, usages);
  // 累计档覆盖全年每一格：年初到该周还没用量的周就是 0，落进「无活动」档
  assert.equal(cumulative.get('2026-02-28'), 0, '累计档之前的周是 0，不是缺值');
  assert.equal(cumulative.get('2026-03-07'), 7, '累计档在当周就带上这笔用量');
  assert.equal(cumulative.get('2026-12-31'), 7, '之后的周累计值保持不变');
});

test('HM-12 分档样本按列取：每周档不会把一列 7 格算成 7 个样本', () => {
  const layout = buildHeatmapLayout(2026);
  // 只有 5 周（周一各一天）有用量：直接拿整张图的值会有 35 个正样本，提前触发分位数。
  const usages = buildDayUsageIndex(
    ['2026-01-05', '2026-01-12', '2026-01-19', '2026-01-26', '2026-02-02']
      .map(day => ({day, tokens: 1_000_000})),
  );
  const weeklySamples = resolveThresholdSamples('week', layout, buildWeekTotals(layout, usages));

  assert.equal(weeklySamples.length, layout.columnCount, '每周档一列一个样本');
  assert.equal(weeklySamples.filter(value => value > 0).length, 5, '5 周有用量只算 5 个正样本');
  assert.deepEqual(resolveHeatmapThresholds(weeklySamples),
    [5_000_000, 10_000_000, 50_000_000, 100_000_000], '样本不足 30 时退回兜底阈值');

  const daySamples = resolveThresholdSamples('day', layout, buildDayUsageIndex([
    {day: '2026-01-05', tokens: 1_000_000},
    {day: '2026-01-06', tokens: 2_000_000},
  ]));
  assert.deepEqual(daySamples.sort((a, b) => a - b), [1_000_000, 2_000_000], '每天档原样透传每日用量');
});

function labelToColumn(layout: ReturnType<typeof buildHeatmapLayout>, month: number): number {
  const label = layout.months.find(item => item.month === month);
  assert.ok(label, `缺少 ${month} 月的标签`);
  return label.column;
}
