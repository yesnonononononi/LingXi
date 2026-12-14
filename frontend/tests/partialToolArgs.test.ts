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
    editsDiffStat,
    type EditItemScan,
    MAX_DIFF_LINES,
    scanEditArgs,
    streamEditLineStat
} from '../src/utils/partialToolArgs';

/** 只要文本对：`Seen/Closed` 这类状态字段另有专门用例，不必让每条断言都被它们淹没。 */
function texts(raw: string): Array<{oldText: string; newText: string}> {
  return scanEditArgs(raw).items.map(item => ({oldText: item.oldText, newText: item.newText}));
}

function first(raw: string): EditItemScan {
  return scanEditArgs(raw).items[0]!;
}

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

test('scanEditArgs：未闭合字符串按已到达部分算，并标记未闭合', () => {
  const partial = '{"path":"a.txt","edits":[{"type":"REPLACE","oldText":"line1\\nline2","newText":"line1';
  assert.deepEqual(texts(partial), [{oldText: 'line1\nline2', newText: 'line1'}]);
  const scan = first(partial);
  assert.equal(scan.oldTextClosed, true);
  assert.equal(scan.newTextClosed, false);
});

test('scanEditArgs：转义符与 \\uXXXX 被劈成两半时不吃错内容', () => {
  assert.deepEqual(texts('{"edits":[{"oldText":"a\\'), [{oldText: 'a', newText: ''}]);
  assert.deepEqual(texts('{"edits":[{"oldText":"a\\u00'), [{oldText: 'a', newText: ''}]);
  assert.deepEqual(texts('{"edits":[{"oldText":"a\\u0041b"}]}'), [{oldText: 'aAb', newText: ''}]);
});

test('scanEditArgs：只认 edits 元素直接键，更深层嵌套的同名键不算', () => {
  const args = '{"path":"a.txt","edits":[{"type":"REPLACE","meta":{"oldText":"nested"},"oldText":"real","newText":""}]}';
  assert.deepEqual(texts(args), [{oldText: 'real', newText: ''}]);
});

test('scanEditArgs：非字符串值不会被记到下一条字符串上', () => {
  const args = '{"edits":[{"anchor":123,"oldText":"x"}]}';
  assert.deepEqual(texts(args), [{oldText: 'x', newText: ''}]);
});

test('scanEditArgs：完全没有参数时给空列表而不是抛错', () => {
  assert.deepEqual(texts(''), []);
  assert.deepEqual(texts('{'), []);
});

test('scanEditArgs：编辑类型决定哪一侧本来就该有内容', () => {
  // DELETE 忽略 newText（与 EditFileToolExecutor 的执行语义一致），模型多传了也不能算成新增
  const del = first('{"path":"a.txt","edits":[{"type":"DELETE","oldText":"x","newText":"y"}]}');
  assert.equal(del.newText, '');
  assert.equal(del.newTextSeen, true);

  // INSERT_* 不需要 oldText：不能因为等它出现而一直不出数字
  const insert = first('{"edits":[{"type":"INSERT_BEFORE","anchor":"a","newText":"b"}]}');
  assert.equal(insert.oldText, '');
  assert.equal(insert.oldTextSeen, true);
  assert.equal(insert.oldTextClosed, true);

  // 类型自身没吐完时不猜运行语义，退回「两侧都需要」的严格口径
  const partial = first('{"edits":[{"type":"DEL');
  assert.equal(partial.editType, null);
  assert.equal(partial.newTextSeen, false);
});

test('scanEditArgs：编辑类型认主字段 op，且统一成大写', () => {
  // Schema 主字段是 op（type 是别名），后端 EditType.fromString 也不区分大小写。
  const byOp = first('{"edits":[{"op":"DELETE","oldText":"x","newText":"y"}]}');
  assert.equal(byOp.editType, 'DELETE');
  assert.equal(byOp.newText, '');

  const lower = first('{"edits":[{"op":"insert_after","anchor":"a","newText":"b"}]}');
  assert.equal(lower.editType, 'INSERT_AFTER');
  assert.equal(lower.oldTextSeen, true, '插入不需要 oldText，不能因为等它出现而一直不出数字');
  assert.deepEqual(streamEditLineStat(scanEditArgs('{"edits":[{"op":"INSERT_AFTER","anchor":"a","newText":"b\\nc"}]}')),
    {plus: 2, minus: 0, degraded: false});
});

test('scanEditArgs：INSERT_AFTER 贴锚点行尾插入时，流式行数不把锚点收尾换行算成新增行', () => {
  const lf = scanEditArgs('{"edits":[{"op":"INSERT_AFTER","anchor":"anchor","newText":"\\nnew\\nlines"}]}');
  assert.deepEqual(streamEditLineStat(lf), {plus: 2, minus: 0, degraded: false});
  assert.deepEqual(editsDiffStat(lf.items), {plus: 2, minus: 0, degraded: false});

  const crlf = scanEditArgs('{"edits":[{"op":"INSERT_AFTER","anchor":"anchor","newText":"\\r\\nnew\\r\\nlines"}]}');
  assert.deepEqual(streamEditLineStat(crlf), {plus: 2, minus: 0, degraded: false});
  assert.deepEqual(editsDiffStat(crlf.items), {plus: 2, minus: 0, degraded: false});

  // 刚吐出开头换行符时还没出现新行内容，不能先闪一个 +1。
  assert.equal(streamEditLineStat(scanEditArgs('{"edits":[{"op":"INSERT_AFTER","anchor":"anchor","newText":"\\n')), null);

  // 锚点自己以换行结尾时，插入文本的首行是真实空行，保留。
  const withEol = scanEditArgs('{"edits":[{"op":"INSERT_AFTER","anchor":"anchor\\n","newText":"\\nnew"}]}');
  assert.deepEqual(streamEditLineStat(withEol), {plus: 2, minus: 0, degraded: false});
  assert.deepEqual(editsDiffStat(withEol.items), {plus: 2, minus: 0, degraded: false});
});

test('streamEditLineStat：参数没写完时不出数字', () => {
  // 新内容还没开始吐：算出来就是「整段删除」，随后又一路回退
  assert.equal(streamEditLineStat(scanEditArgs('{"edits":[{"type":"REPLACE","oldText":"a\\nb\\nc","newText":"')), null);
  // 新内容这一侧连键都还没到
  assert.equal(streamEditLineStat(scanEditArgs('{"edits":[{"type":"REPLACE","oldText":"a\\nb\\nc"')), null);
  // 两侧都还没开始
  assert.equal(streamEditLineStat(scanEditArgs('{"edits":[{"type":"REPLACE"')), null);
});

test('streamEditLineStat：两侧都有内容后按块内差异给数，多锚点逐项累加', () => {
  assert.deepEqual(
    streamEditLineStat(scanEditArgs('{"edits":[{"type":"REPLACE","oldText":"a\\nb\\nc","newText":"a\\nb\\nc\\nd')),
    {plus: 1, minus: 0, degraded: false}
  );
  // DELETE：不需要 newText 也能出数字
  assert.deepEqual(
    streamEditLineStat(scanEditArgs('{"edits":[{"type":"DELETE","oldText":"x\\ny"}]}')),
    {plus: 0, minus: 2, degraded: false}
  );
  // 第一项已成、第二项还在等 newText 时，先保留第一项数字而不丢失
  assert.deepEqual(
    streamEditLineStat(scanEditArgs('{"edits":[{"type":"REPLACE","oldText":"a","newText":"A\\nB"},{"type":"REPLACE","oldText":"c\\nd","newText":"')),
    {plus: 2, minus: 1, degraded: false}
  );
  // 两项都具备可信内容时求和
  assert.deepEqual(
    editsDiffStat(scanEditArgs('{"edits":[{"type":"REPLACE","oldText":"a","newText":"A\\nB"},{"type":"DELETE","oldText":"c\\nd"}]}').items),
    {plus: 2, minus: 3, degraded: false}
  );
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
