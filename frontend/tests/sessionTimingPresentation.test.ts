/**
 * 会话时序展示派生：只守三条「错了就会被当成 0」的规则。
 *
 * <p>1) 未知值不渲染（返回空串/空行），绝不补 0；
 * 2) 毫秒按量级选单位，短耗时不能变成 `0.0 s`；
 * 3) 行顺序固定，模板不参与排序。</p>
 */
import test from 'node:test';
import assert from 'node:assert/strict';
import {
  formatDuration,
  formatTokensPerSecond,
  resolveTimingRows,
} from '../src/views/chat/sessionTimingPresentation';
import type {SessionTimingStats} from '../src/types/tokenAudit';

const timing = (overrides: Partial<SessionTimingStats> = {}): SessionTimingStats => ({
  timedTurnCount: 2,
  modelMillis: null,
  avgFirstTokenMillis: null,
  tokensPerSecond: null,
  cacheHitRatio: null,
  outputTokens: null,
  toolCallCount: null,
  ...overrides,
});

test('未知耗时与速度返回空串，不当 0 显示', () => {
  assert.equal(formatDuration(null), '');
  assert.equal(formatDuration(undefined), '');
  assert.equal(formatTokensPerSecond(null), '');
  assert.deepEqual(resolveTimingRows(timing()), []);
  assert.deepEqual(resolveTimingRows(null), []);
});

test('毫秒按量级选单位：不足 1 秒仍是毫秒，不出现 0.0 s', () => {
  assert.equal(formatDuration(0), '0 ms');
  assert.equal(formatDuration(420), '420 ms');
  assert.equal(formatDuration(3600), '3.6 s');
  assert.equal(formatDuration(72_000), '1 m 12 s');
});

test('行顺序固定，且只有已知项出现', () => {
  const rows = resolveTimingRows(timing({
    modelMillis: 3000,
    avgFirstTokenMillis: 400,
    tokensPerSecond: 42.66,
    outputTokens: 1500,
    toolCallCount: 0,
    cacheHitRatio: 0.6,
  }));
  assert.deepEqual(rows.map(row => row.key), [
    'modelMillis', 'avgFirstTokenMillis', 'tokensPerSecond', 'outputTokens', 'toolCallCount', 'cacheHitRatio',
  ]);
  assert.equal(rows[2]?.valueText, '42.7 tok/s');
  // 工具调用 0 次是真实值，照常渲染；与「未知」不同。
  assert.equal(rows[4]?.valueText, '0');
  assert.equal(rows[5]?.valueText, '60.0%');
});
