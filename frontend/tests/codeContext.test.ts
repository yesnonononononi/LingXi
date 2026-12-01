import assert from 'node:assert/strict';
import test from 'node:test';
import {buildNearbyContext} from '../src/utils/codeContext';

const file = Array.from({length: 60}, (_, index) => `line-${index + 1}`);

test('上下文带行号，被解释的行加 > 标记', () => {
  const text = buildNearbyContext(file, {range: {start: 5, end: 6}, radius: 2, limit: 1000});
  assert.equal(
    text,
    ['3 | line-3', '4 | line-4', '> 5 | line-5', '> 6 | line-6', '7 | line-7', '8 | line-8'].join('\n'),
    '行号与选区标记是模型定位这段代码的唯一依据'
  );
});

test('超长时先丢远处的行，且优先保选区下方', () => {
  // 每行渲染后约 10 字符，上限只够 5 行：选区 2 行 + 下方 2 行 + 上方 1 行
  const text = buildNearbyContext(file, {range: {start: 30, end: 31}, radius: 10, limit: 60});
  const lines = text.split('\n');
  assert.ok(lines.some(line => line.startsWith('> 30 |')), '选区必须在：它是被解释的对象');
  assert.ok(lines.some(line => line.startsWith('> 31 |')), '选区必须在：它是被解释的对象');
  assert.ok(lines.includes('32 | line-32'), '选区立刻往下的那行必须留下：代码解释常靠它');
  assert.ok(!lines.includes('20 | line-20'), '远处的行先丢，别把预算耗在离得最远的那头');
  assert.equal(lines[0], '…', '被砍掉的一端要留省略记号，否则读起来像文件从第 30 行开始');
});

test('区间超出文件长度时按边界收口，不越界取空行', () => {
  const text = buildNearbyContext(file.slice(0, 3), {range: {start: 2, end: 99}, radius: 5, limit: 1000});
  assert.equal(text, ['1 | line-1', '> 2 | line-2', '> 3 | line-3'].join('\n'));
  assert.equal(buildNearbyContext([], {range: {start: 1, end: 1}, radius: 5, limit: 100}), '');
});
