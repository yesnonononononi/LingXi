/**
 * 统一差异与全文合并的单测。
 *
 * <p>重点是「删除行不消耗全文行、新增行必须消耗全文行」这一对方向相反的推进规则：
 * 弄反一次，后面所有行号与内容都会整体错位。反过来「新增行不推进旧行号」同样重要，
 * 否则交替出现的增删块会把后续删除行的行号越推越远。</p>
 */
import test from 'node:test';
import assert from 'node:assert/strict';
import {
  buildDiffDisplayItems,
  mergeDiffOnly,
  mergeFullFileDiff,
  parseUnifiedDiff,
  type MergedDiffLine,
} from '../src/utils/fileDiff';

test('parseUnifiedDiff：只认 @@ 头之后的 +-空格 行，忽略 No newline 标记', () => {
  const hunks = parseUnifiedDiff([
    '--- a.txt', '+++ a.txt',
    '@@ -1,2 +1,3 @@',
    ' a', '-b', '+B', '+c',
    '\\ No newline at end of file',
  ].join('\n'));
  assert.equal(hunks.length, 1);
  assert.deepEqual(hunks[0], {
    oldStart: 1, newStart: 1,
    lines: [{ type: ' ', text: 'a' }, { type: '-', text: 'b' }, { type: '+', text: 'B' }, { type: '+', text: 'c' }],
  });
});

test('mergeFullFileDiff：删除行插入原位置，新增行替换全文对应行', () => {
  const full = 'alpha\nBETA\ngamma\n';
  const diff = ['--- a', '+++ b', '@@ -1,3 +1,3 @@', ' alpha', '-beta', '+BETA', ' gamma'].join('\n');

  assert.deepEqual(mergeFullFileDiff(full, diff), [
    { kind: 'context', lineNumber: 1, text: 'alpha' },
    { kind: 'del', lineNumber: 2, text: 'beta' },
    { kind: 'add', lineNumber: 2, text: 'BETA' },
    { kind: 'context', lineNumber: 3, text: 'gamma' },
  ]);
});

test('mergeFullFileDiff：hunk 覆盖不到的尾部行按上下文补齐', () => {
  // 全文是编辑后的内容，新增行文本以全文为准。
  const full = 'A\nb\nc\nd\n';
  const diff = ['@@ -1,1 +1,1 @@', '-a', '+A'].join('\n');
  const merged = mergeFullFileDiff(full, diff);

  assert.deepEqual(merged.map(line => [line.kind, line.lineNumber, line.text]), [
    ['del', 1, 'a'],
    ['add', 1, 'A'],
    ['context', 2, 'b'],
    ['context', 3, 'c'],
    ['context', 4, 'd'],
  ]);
});

test('mergeFullFileDiff：纯删除不产生新增行，行号仍连续', () => {
  const full = 'a\nc\n';
  const diff = ['@@ -1,2 +1,1 @@', ' a', '-b'].join('\n');
  const merged = mergeFullFileDiff(full, diff);

  assert.deepEqual(merged, [
    { kind: 'context', lineNumber: 1, text: 'a' },
    { kind: 'del', lineNumber: 2, text: 'b' },
    { kind: 'context', lineNumber: 2, text: 'c' },
  ]);
});

test('mergeFullFileDiff：交替增删时旧行号不被新增行推走', () => {
  // 全文按新形态给：old A/old B 已被替换，删除行要标自己在旧文件里的行号。
  const full = 'l1\nl2\nnew A\nnew B\nk1\nk2';
  const diff = [
    '--- a', '+++ b',
    '@@ -3,4 +3,4 @@',
    '-old A', '+new A', '-old B', '+new B', ' k1', ' k2',
  ].join('\n');

  assert.deepEqual(mergeFullFileDiff(full, diff).map(line => [line.kind, line.lineNumber, line.text]), [
    ['context', 1, 'l1'],
    ['context', 2, 'l2'],
    ['del', 3, 'old A'],
    ['add', 3, 'new A'],
    ['del', 4, 'old B'],
    ['add', 4, 'new B'],
    ['context', 5, 'k1'],
    ['context', 6, 'k2'],
  ]);
});

test('mergeFullFileDiff：前一 hunk 增行后，后一 hunk 仍按新文件行号落位', () => {
  // 全文是新文件：第一段插入 NEW 让后续行整体下移一行。后一 hunk 只能用 `+` 侧起始行定位，
  // 用 `-` 侧起始行会提前一行开始扫全文，把上下文行和增删行一起标错位。
  const full = 'a\nb\nNEW\nc\nd\ne\nF';
  const diff = [
    '@@ -1,2 +1,3 @@',
    ' a', ' b', '+NEW',
    '@@ -6,1 +7,1 @@',
    '-f', '+F',
  ].join('\n');

  assert.deepEqual(mergeFullFileDiff(full, diff).map(line => [line.kind, line.lineNumber, line.text]), [
    ['context', 1, 'a'],
    ['context', 2, 'b'],
    ['add', 3, 'NEW'],
    ['context', 4, 'c'],
    ['context', 5, 'd'],
    ['context', 6, 'e'],
    ['del', 6, 'f'],
    ['add', 7, 'F'],
  ]);
});

test('mergeFullFileDiff：全文不是该差异的新侧时，新侧行号退化为 null', () => {
  // 记录之后文件又被改过：全文首行已经不是差异说的高 A，位置作废，不给错行号。
  const full = 'x\ny\nz\n';
  const diff = ['@@ -1,2 +1,2 @@', '-a', '+A', ' b'].join('\n');

  assert.deepEqual(mergeFullFileDiff(full, diff).map(line => [line.kind, line.lineNumber, line.text]), [
    ['del', 1, 'a'],
    ['add', null, 'A'],
    ['context', null, 'b'],
    // 尾部不在任何 hunk 里，就是全文自身的行，编号仍然可信。
    ['context', 3, 'z'],
  ]);
});

test('mergeFullFileDiff：失配的 hunk 不让后续 hunk 重复铺一遍全文', () => {
  // 首段失配（磁盘上已是 SECOND-later），后一段仍与全文对齐：后一段要接着往下落位，
  // 不能因为前一段没从全文里消费行，就把 b/c 那一段再画一遍。
  const full = 'SECOND-later\nb\nc\nF\ne';
  const diff = [
    '@@ -1,2 +1,2 @@', '-second', '+SECOND', ' b',
    '@@ -4,1 +4,1 @@', '-f', '+F',
  ].join('\n');

  assert.deepEqual(mergeFullFileDiff(full, diff).map(line => [line.kind, line.lineNumber, line.text]), [
    ['del', 1, 'second'],
    ['add', null, 'SECOND'],
    ['context', null, 'b'],
    ['context', 3, 'c'],
    ['del', 4, 'f'],
    ['add', 4, 'F'],
    ['context', 5, 'e'],
  ]);
});

test('mergeFullFileDiff：失配 hunk 里的上下文行也要推进旧行号', () => {
  // 全文与差异说的内容对不上（记录之后文件又被改过）：上下文行照样占旧文件的一行，
  // 漏推进会让删除行的旧行号从 12 退回 10 —— 用户看到的是「删掉的是上面那一行」。
  const full = 'x\ny\nz\n';
  const diff = ['@@ -10,4 +10,4 @@', ' c1', ' c2', '-old', '+new', ' '].join('\n');

  assert.deepEqual(mergeFullFileDiff(full, diff).map(line => [line.kind, line.lineNumber]), [
    ['context', 1],
    ['context', 2],
    ['context', 3],
    ['context', null],
    ['context', null],
    ['del', 12],
    ['add', null],
  ]);
});

test('mergeFullFileDiff：旧口径差异末尾的哨兵行不参与比对，也不渲染', () => {
  // 修复前的差异生成把文件末换行也算一行，hunk 末尾多一条空上下文行。
  // 全文按真实行切分没有这一行：既不能因此判定失配，也不能把它画成一个编号越界的空行。
  const full = 'a\nb\nc\nd\nnew\n';
  const diff = ['@@ -2,5 +2,5 @@', ' b', ' c', ' d', '-old', '+new', ' '].join('\n');

  assert.deepEqual(mergeFullFileDiff(full, diff).map(line => [line.kind, line.lineNumber, line.text]), [
    ['context', 1, 'a'],
    ['context', 2, 'b'],
    ['context', 3, 'c'],
    ['context', 4, 'd'],
    ['del', 5, 'old'],
    ['add', 5, 'new'],
  ]);
});

test('mergeDiffOnly：拿不到当前全文时只画差异本身，行号口径与合并路径一致', () => {
  // 文件已不在磁盘上（本轮删掉的）：每个 hunk 的新旧行号各自推进，
  // 不能让新增行去推旧行号 —— 交替增删块里后续删除行的行号会被越推越远。
  const diff = ['@@ -3,4 +3,4 @@', '-old A', '+new A', '-old B', '+new B', ' k1', ' k2'].join('\n');

  assert.deepEqual(mergeDiffOnly(diff).map(line => [line.kind, line.lineNumber, line.text]), [
    ['del', 3, 'old A'],
    ['add', 3, 'new A'],
    ['del', 4, 'old B'],
    ['add', 4, 'new B'],
    ['context', 5, 'k1'],
    ['context', 6, 'k2'],
  ]);
});

test('mergeDiffOnly：整份删除的差异全部是删除行，空差异不画任何行', () => {
  const deleted = ['@@ -1,3 +0,0 @@', '-a', '-b', '-c'].join('\n');
  assert.deepEqual(mergeDiffOnly(deleted).map(line => [line.kind, line.lineNumber]), [
    ['del', 1], ['del', 2], ['del', 3],
  ]);
  assert.deepEqual(mergeDiffOnly(''), []);
});

test('mergeFullFileDiff：空差异等于原样返回全文', () => {
  assert.deepEqual(mergeFullFileDiff('a\nb\n', ''), [
    { kind: 'context', lineNumber: 1, text: 'a' },
    { kind: 'context', lineNumber: 2, text: 'b' },
  ]);
});

test('mergeFullFileDiff：CRLF 全文与 LF 差异仍能对齐', () => {
  const full = 'alphaX\r\nBETA\r\n';
  const diff = ['@@ -1,2 +1,2 @@', '-alpha', '+alphaX', ' BETA'].join('\n');
  const merged = mergeFullFileDiff(full, diff);

  assert.deepEqual(merged.map(line => [line.kind, line.text]), [
    ['del', 'alpha'], ['add', 'alphaX'], ['context', 'BETA'],
  ]);
});

test('mergeFullFileDiff：前 hunk 越过下一 hunk 起点时，后者不再按错位下标对齐全文', () => {
  const full = 'X\nY\nZ\n';
  const diff = [
    '@@ -1,3 +1,3 @@',
    ' x', ' y', ' z',
    '@@ -2,2 +2,2 @@',
    '-old', '+Y', ' Z',
  ].join('\n');

  assert.deepEqual(mergeFullFileDiff(full, diff).map(line => [line.kind, line.lineNumber, line.text]), [
    ['context', null, 'x'],
    ['context', null, 'y'],
    ['context', null, 'z'],
    ['del', 2, 'old'],
    ['add', null, 'Y'],
    ['context', null, 'Z'],
  ]);
});

function makeContextLines(count: number, startLine = 1): MergedDiffLine[] {
  return Array.from({ length: count }, (_, idx) => ({
    kind: 'context' as const,
    lineNumber: startLine + idx,
    text: `ctx-${startLine + idx}`,
  }));
}

test('buildDiffDisplayItems：相邻两个改动块间隔恰好 35 行时不折叠', () => {
  const lines: MergedDiffLine[] = [
    { kind: 'add', lineNumber: 1, text: 'a' },
    ...makeContextLines(35, 2),
    { kind: 'del', lineNumber: 37, text: 'b' },
  ];
  const items = buildDiffDisplayItems(lines);
  assert.equal(items.length, lines.length);
  assert.ok(items.every(item => item.kind === 'line'));
});

test('buildDiffDisplayItems：相邻两个改动块间隔大于 35 行时折叠中间段并保留两端各 3 行上下文', () => {
  const lines: MergedDiffLine[] = [
    { kind: 'add', lineNumber: 1, text: 'a' },
    ...makeContextLines(36, 2),
    { kind: 'add', lineNumber: 38, text: 'b' },
  ];
  const items = buildDiffDisplayItems(lines);
  const foldItems = items.filter(item => item.kind === 'fold');
  assert.equal(foldItems.length, 1);
  assert.deepEqual(foldItems[0], {
    kind: 'fold',
    id: 'mid-4-34',
    zone: 'mid',
    startIndex: 4,
    endIndex: 34,
    lineCount: 30,
    startLineNumber: 5,
    endLineNumber: 34,
  });
  // 1 改动 + 3 上下文 + 1 折叠条 + 3 上下文 + 1 改动 = 9
  assert.equal(items.length, 9);
  assert.equal(items[8]!.kind, 'line');
  if (items[8]!.kind === 'line') {
    assert.equal(items[8]!.index, 37);
  }

  // 展开该折叠块后恢复全部原始行与下标
  const expanded = buildDiffDisplayItems(lines, new Set(['mid-4-34']));
  assert.equal(expanded.length, lines.length);
  assert.ok(expanded.every((item, idx) => item.kind === 'line' && item.index === idx));
});

test('buildDiffDisplayItems：首部与尾部超过 35 行时分别折叠并保留靠近改动块的 3 行上下文', () => {
  const lines: MergedDiffLine[] = [
    ...makeContextLines(36, 1),
    { kind: 'add', lineNumber: 37, text: 'only-change' },
    ...makeContextLines(36, 38),
  ];
  const items = buildDiffDisplayItems(lines);
  const folds = items.filter(item => item.kind === 'fold');
  assert.equal(folds.length, 2);
  assert.deepEqual(folds[0], {
    kind: 'fold',
    id: 'head-0-33',
    zone: 'head',
    startIndex: 0,
    endIndex: 33,
    lineCount: 33,
    startLineNumber: 1,
    endLineNumber: 33,
  });
  assert.deepEqual(folds[1], {
    kind: 'fold',
    id: 'tail-40-73',
    zone: 'tail',
    startIndex: 40,
    endIndex: 73,
    lineCount: 33,
    startLineNumber: 41,
    endLineNumber: 73,
  });
  // 1 head fold + 3 ctx + 1 add + 3 ctx + 1 tail fold = 9
  assert.equal(items.length, 9);
});

test('buildDiffDisplayItems：全文没有任何改动行时不折叠', () => {
  const lines = makeContextLines(60, 1);
  const items = buildDiffDisplayItems(lines);
  assert.equal(items.length, lines.length);
  assert.ok(items.every(item => item.kind === 'line'));
});

test('buildDiffDisplayItems：支持向上与向下增量披露且折叠 ID 保持稳定', () => {
  const lines: MergedDiffLine[] = [
    { kind: 'add', lineNumber: 1, text: 'a' },
    ...makeContextLines(36, 2),
    { kind: 'add', lineNumber: 38, text: 'b' },
  ];
  const reveals = new Map([['mid-4-34', { top: 10, bottom: 10 }]]);
  const items = buildDiffDisplayItems(lines, undefined, { partialReveals: reveals });
  const folds = items.filter(item => item.kind === 'fold');
  assert.equal(folds.length, 1);
  assert.deepEqual(folds[0], {
    kind: 'fold',
    id: 'mid-4-34',
    zone: 'mid',
    startIndex: 14,
    endIndex: 24,
    lineCount: 10,
    startLineNumber: 15,
    endLineNumber: 24,
  });

  // 披露总数覆盖全部折叠行时，折叠条自动消失
  const fullyRevealed = buildDiffDisplayItems(
    lines,
    undefined,
    { partialReveals: new Map([['mid-4-34', { top: 20, bottom: 20 }]]) },
  );
  assert.equal(fullyRevealed.length, lines.length);
  assert.ok(fullyRevealed.every(item => item.kind === 'line'));
});
