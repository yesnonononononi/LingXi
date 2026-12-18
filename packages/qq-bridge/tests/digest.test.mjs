import test from 'node:test';
import assert from 'node:assert/strict';
import { DigestCollector, formatDuration, truncate } from '../src/digest.mjs';

function collectorAt(clock) {
  return new DigestCollector({ maxChars: 50, now: () => clock.value });
}

test('一轮完成：聚合成一条摘要，中间事件不外吐', () => {
  const clock = { value: 1000 };
  const collector = collectorAt(clock);

  assert.equal(collector.handle('EXECUTION_STARTED', {}), null);
  assert.equal(collector.handle('PARTIAL_TEXT', { content: '半截' }), null);
  assert.equal(collector.handle('TOOL_COMPLETED', { toolName: 'read_file' }), null);
  assert.equal(collector.handle('TOOL_COMPLETED', { toolName: 'edit_file' }), null);
  assert.equal(collector.handle('AI_MESSAGE', { text: '跑完了，测试全绿。' }), null);

  clock.value = 1000 + 12_000;
  const out = collector.handle('EXECUTION_COMPLETED', {});
  assert.equal(out.kind, 'summary');
  assert.match(out.text, /^✅ 完成 · 12s · 工具调用 2 次/);
  assert.match(out.text, /测试全绿/);
});

test('暂停不归 digest 管（归审批回流），失败/停止立刻外吐', () => {
  const collector = collectorAt({ value: 0 });
  assert.equal(collector.handle('EXECUTION_SUSPENDED', {}), null);
  const failed = collector.handle('EXECUTION_FAILED', { errMsg: 'boom' });
  assert.equal(failed.kind, 'notice');
  assert.match(failed.text, /boom/);
  assert.equal(collector.handle('EXECUTION_CANCELLED', {}).kind, 'notice');
});

test('长文本截断并提示去看桌面端', () => {
  const clock = { value: 0 };
  const collector = collectorAt(clock);
  collector.handle('EXECUTION_STARTED', {});
  collector.handle('AI_MESSAGE', { text: 'x'.repeat(200) });
  const out = collector.handle('EXECUTION_COMPLETED', {});
  assert.ok(out.text.includes('内容过长'));
});

test('新的一轮重置状态：不会把上一轮的工具计数和文本带过来', () => {
  const clock = { value: 0 };
  const collector = collectorAt(clock);
  collector.handle('EXECUTION_STARTED', {});
  collector.handle('TOOL_COMPLETED', {});
  collector.handle('AI_MESSAGE', { text: '上一轮' });
  collector.handle('EXECUTION_COMPLETED', {});

  collector.handle('EXECUTION_STARTED', {});
  const out = collector.handle('EXECUTION_COMPLETED', {});
  assert.doesNotMatch(out.text, /工具调用/);
  assert.doesNotMatch(out.text, /上一轮/);
});

test('时长格式与截断边界', () => {
  assert.equal(formatDuration(9_400), '9s');
  assert.equal(formatDuration(72_000), '1m12s');
  assert.equal(formatDuration(3_600_000), '1h0m');
  assert.equal(truncate('短', 10), '短');
  assert.ok(truncate('y'.repeat(30), 10).startsWith('y'.repeat(10)));
});
