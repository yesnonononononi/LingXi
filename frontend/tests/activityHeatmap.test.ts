import test from 'node:test';
import assert from 'node:assert/strict';
import {
  buildDayCountIndex,
  buildHeatmapLayout,
  formatTzOffsetLabel,
  resolveHeatmapLevel,
  resolveHeatmapThresholds,
  resolveTzOffsetMinutes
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

test('HM-2 年首年尾补位格标记为「不在年内」，渲染层才能画成无数据而不是 0 次', () => {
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
  assert.deepEqual(resolveHeatmapThresholds([1, 2, 3]), [1, 3, 6, 10], '少于 30 天有活动时分位数没有意义，必须用固定兜底');

  const spread = Array.from({length: 60}, (_, index) => index + 1);
  const thresholds = resolveHeatmapThresholds(spread);
  assert.equal(thresholds.length, 4);
  for (let index = 1; index < thresholds.length; index += 1) {
    assert.ok((thresholds[index] as number) > (thresholds[index - 1] as number),
      `档位边界必须严格递增，否则四档配色会合并成同一档，实际=${JSON.stringify(thresholds)}`);
  }

  const flat = Array.from({length: 60}, () => 5);
  const flatThresholds = resolveHeatmapThresholds(flat);
  assert.deepEqual(flatThresholds, [5, 6, 7, 8], '数据高度集中时也要强制拉开档次');
});

test('HM-6 次数映射档位：0 次是无活动，超过最高档仍是第 4 档', () => {
  const thresholds = [1, 3, 6, 10];
  assert.equal(resolveHeatmapLevel(0, thresholds), 0);
  assert.equal(resolveHeatmapLevel(-3, thresholds), 0, '负数是脏数据，不能落进任何有颜色的档');
  assert.equal(resolveHeatmapLevel(1, thresholds), 1);
  assert.equal(resolveHeatmapLevel(2, thresholds), 2);
  assert.equal(resolveHeatmapLevel(4, thresholds), 3);
  assert.equal(resolveHeatmapLevel(7, thresholds), 4);
  assert.equal(resolveHeatmapLevel(999, thresholds), 4, '超过最高档必须封顶在第 4 档，不能越界取色');
});

test('HM-7 日期索引：查得到就是次数，查不到必须是 undefined（不能返回 0）', () => {
  const index = buildDayCountIndex([{day: '2026-03-02', count: 3}, {day: '2026-03-05', count: 1}]);
  assert.equal(index.get('2026-03-02'), 3);
  assert.equal(index.get('2026-03-05'), 1);
  assert.equal(index.get('2026-03-03'), undefined,
    '没有活动的天必须取不到值：返回 0 会让渲染层分不清「没活动」与「不在查询范围」');
});

test('HM-8 时区偏移符号：getTimezoneOffset 是「UTC 减本地」，传给后端要取反', () => {
  const east8 = {getTimezoneOffset: () => -480} as unknown as Date;
  assert.equal(resolveTzOffsetMinutes(east8), 480, '东八区必须传 +480，符号反了会把每天的活动挪到前一天');

  const west5 = {getTimezoneOffset: () => 300} as unknown as Date;
  assert.equal(resolveTzOffsetMinutes(west5), -300);
});

test('HM-9 时区标签：西半球不能渲染成 UTC--5，半小时时区要保留小数', () => {
  assert.equal(formatTzOffsetLabel(480), 'UTC+8');
  assert.equal(formatTzOffsetLabel(0), 'UTC+0', 'UTC 也要带符号：空字符串会让副标题变成「· 」');
  assert.equal(formatTzOffsetLabel(-300), 'UTC-5', 'minutes/60 直接拼字符串会得到 UTC--5');
  assert.equal(formatTzOffsetLabel(330), 'UTC+5.5', '印度等半小时时区丢小数等于把时区标错');
  assert.equal(formatTzOffsetLabel(-210), 'UTC-3.5');
  assert.equal(formatTzOffsetLabel(Number.NaN), 'UTC');
});

function labelToColumn(layout: ReturnType<typeof buildHeatmapLayout>, month: number): number {
  const label = layout.months.find(item => item.month === month);
  assert.ok(label, `缺少 ${month} 月的标签`);
  return label.column;
}
