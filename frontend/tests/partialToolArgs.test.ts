/**
 * 流式参数累积与块内行级统计的单测。
 *
 * <p>覆盖三种「流式下必然出现」的畸形输入：分片停在字符串中间、转义符被劈成两半、
 * 偏移对不上（重复帧/断层）。这几种情况下宁可少算一帧，也不能算错。</p>
 */
import test from 'node:test';
import assert from 'node:assert/strict';
import {
  applyArgChunk,
  blockDiffStat,
  countLines,
  countLines as lines,
  extractEditTexts,
  MAX_DIFF_LINES
} from '../src/utils/partialToolArgs';

test('applyArgChunk：偏移连续才拼接，重复帧与断层一律不猜', () => {
  assert.equal(applyArgChunk('', 0, '{"pa'), '{"pa');
  assert.equal(applyArgChunk('{"pa', 4, 'th":'), '{"path":');
  // 重复帧：偏移落在已收内容中间，丢弃
  assert.equal(applyArgChunk('{"path":', 2, 'th":'), '{"path":');
  // 断层：偏移超过已收长度，丢弃
  assert.equal(applyArgChunk('{"pa', 9, 'th":'), '{"pa');
  // 老生产者不带偏移：按到达顺序拼接
  assert.equal(applyArgChunk('{"pa', undefined, 'th":'), '{"path":');
  assert.equal(applyArgChunk('{"pa', 0, ''), '{"pa');
});

test('extractEditTexts：未闭合字符串按已到达部分算', () => {
  const partial = '{"type":"REPLACE","path":"a.txt","oldText":"line1\\nline2","newText":"line1';
  assert.deepEqual(extractEditTexts(partial), {oldText: 'line1\nline2', newText: 'line1'});
});

test('extractEditTexts：转义符与 \\uXXXX 被劈成两半时不吃错内容', () => {
  assert.deepEqual(extractEditTexts('{"oldText":"a\\'), {oldText: 'a', newText: ''});
  assert.deepEqual(extractEditTexts('{"oldText":"a\\u00'), {oldText: 'a', newText: ''});
  assert.deepEqual(extractEditTexts('{"oldText":"a\\u0041b"}'), {oldText: 'aAb', newText: ''});
});

test('extractEditTexts：只认顶层键，嵌套对象里的同名键不算', () => {
  const args = '{"type":"REPLACE","meta":{"oldText":"nested"},"oldText":"real","newText":""}';
  assert.deepEqual(extractEditTexts(args), {oldText: 'real', newText: ''});
});

test('extractEditTexts：非字符串值不会被记到下一条字符串上', () => {
  const args = '{"anchor":123,"oldText":"x"}';
  assert.deepEqual(extractEditTexts(args), {oldText: 'x', newText: ''});
});

test('extractEditTexts：完全没有参数时给空串而不是抛错', () => {
  assert.deepEqual(extractEditTexts(''), {oldText: '', newText: ''});
  assert.deepEqual(extractEditTexts('{'), {oldText: '', newText: ''});
});

test('blockDiffStat：与后端口径一致地统计增删行数', () => {
  // 纯追加一行：只增不删
  assert.deepEqual(blockDiffStat('a\nb\nc', 'a\nb\nc\nd'), {plus: 1, minus: 0, degraded: false});
  // 改一行
  assert.deepEqual(blockDiffStat('a\nb\nc', 'a\nx\nc'), {plus: 1, minus: 1, degraded: false});
  // 新内容包含旧内容：相同行不重复计成删除
  assert.deepEqual(blockDiffStat('a\nb\nc', 'a\nb\nc\nd'), {plus: 1, minus: 0, degraded: false});
  // INSERT：旧侧没有内容
  assert.deepEqual(blockDiffStat('', 'x\ny'), {plus: 2, minus: 0, degraded: false});
  // DELETE：新侧没有内容
  assert.deepEqual(blockDiffStat('x\ny', ''), {plus: 0, minus: 2, degraded: false});
  // 末尾换行不是内容差异
  assert.deepEqual(blockDiffStat('a\nb\n', 'a\nb'), {plus: 0, minus: 0, degraded: false});
  // CRLF 与 LF 同一口径
  assert.deepEqual(blockDiffStat('a\r\nb\r\n', 'a\nb\n'), {plus: 0, minus: 0, degraded: false});
});

test('blockDiffStat：超过阈值退化为块行数并显式标记', () => {
  const big = Array.from({length: MAX_DIFF_LINES + 1}, (_, i) => `line${i}`).join('\n');
  const stat = blockDiffStat(big, `${big}\nline-extra`);
  assert.equal(stat.degraded, true);
  assert.equal(stat.minus, MAX_DIFF_LINES + 1);
  assert.equal(stat.plus, MAX_DIFF_LINES + 2);
});

test('countLines：空文本 0 行，末尾换行不多算', () => {
  assert.equal(lines(''), 0);
  assert.equal(lines('a'), 1);
  assert.equal(lines('a\n'), 1);
  assert.equal(lines('a\nb\n'), 2);
  assert.equal(countLines('a\r\nb'), 2);
});
