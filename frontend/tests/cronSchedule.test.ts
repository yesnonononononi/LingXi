import test from 'node:test';
import assert from 'node:assert/strict';
import {
  defaultCronSchedule,
  parseCronExpression,
  serializeCronSchedule,
  to12Hour,
  to24Hour,
} from '../src/utils/cronSchedule.ts';

test('parseCronExpression 与 serializeCronSchedule 双向往返无损', () => {
  const cases = [
    {expr: '0 9 * * 1-5', freq: 'weekdays', hour: 9, minute: 0},
    {expr: '30 14 * * *', freq: 'daily', hour: 14, minute: 30},
    {expr: '15 8 * * 1,3,5', freq: 'weekly', hour: 8, minute: 15},
    {expr: '0 0 15 * *', freq: 'monthly', hour: 0, minute: 0},
    {expr: '45 * * * *', freq: 'hourly', hour: 9, minute: 45},
  ] as const;

  for (const item of cases) {
    const parsed = parseCronExpression(item.expr);
    assert.ok(parsed, `应当能解析 ${item.expr}`);
    assert.equal(parsed.frequency, item.freq);
    assert.equal(parsed.hour, item.hour);
    assert.equal(parsed.minute, item.minute);
    assert.equal(serializeCronSchedule(parsed), item.expr);
  }
});

test('12 小时制与 24 小时制边界转换正确（午夜 12 AM 与正午 12 PM）', () => {
  assert.deepEqual(to12Hour(0), {hour12: 12, meridiem: 'AM'});
  assert.deepEqual(to12Hour(9), {hour12: 9, meridiem: 'AM'});
  assert.deepEqual(to12Hour(12), {hour12: 12, meridiem: 'PM'});
  assert.deepEqual(to12Hour(21), {hour12: 9, meridiem: 'PM'});

  assert.equal(to24Hour(12, 'AM'), 0);
  assert.equal(to24Hour(9, 'AM'), 9);
  assert.equal(to24Hour(12, 'PM'), 12);
  assert.equal(to24Hour(9, 'PM'), 21);
});

test('无法无损映射的复杂 Cron 表达式返回 null 而不强行覆盖', () => {
  assert.equal(parseCronExpression('*/15 9-18 * * 1-5'), null);
  assert.equal(parseCronExpression(''), null);
  assert.equal(serializeCronSchedule(defaultCronSchedule()), '0 9 * * 1-5');
});
