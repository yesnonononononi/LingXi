/**
 * 编辑工具正文 diff 的渲染契约。
 *
 * <p>核心判据只有一条：正文必须是**比较过的**逐行差异，而不是「旧块全删 + 新块全增」。
 * 后者在模型带上下文调用时会把被改的一行淹在整块红绿里，且与卡片头部由后端整文件
 * Myers 算出的 `+N −M` 自相矛盾。</p>
 */
import test from 'node:test';
import assert from 'node:assert/strict';
import {buildMutationDiff, buildPatchDiff, MAX_RENDERED_DIFF_LINES} from '../src/utils/fileMutationDiff';

/** 造一次 edit_file 调用；行号区间显式给，避免用例依赖默认值。 */
function edit(args: Record<string, unknown>, oldStartLine?: number, newStartLine?: number) {
  return buildMutationDiff({toolName: 'edit_file', query: JSON.stringify(args), oldStartLine, newStartLine});
}

/** 「增删行」视图：只关心哪些行被判成新增/删除，上下文行不进断言。 */
function changes(result: ReturnType<typeof buildMutationDiff>): string[] {
  return (result?.lines ?? [])
    .filter(line => line.kind !== 'context')
    .map(line => `${line.kind}:${line.text}`);
}

test('只改一行时，未变动的上下文行不得被标成增删', () => {
  const result = edit({type: 'REPLACE', oldText: 'a\nb\nc\nd\ne\nf', newText: 'a\nb\nX\nd\ne\nf'}, 10, 10);
  assert.deepEqual(changes(result), ['del:c', 'add:X']);
  // 5 行上下文 + 1 删 1 增；旧实现是「整块 6 删 + 整块 6 增」，共 12 行。
  assert.equal(result?.lines.length, 7);
  assert.equal(result?.lines.filter(line => line.kind === 'context').length, 5);
});

test('删行在前、增行在后，行号由比较结果的位置推进', () => {
  const result = edit({type: 'REPLACE', oldText: '旧一\n旧二', newText: '新一'}, 12, 12);
  assert.deepEqual(result?.lines, [
    {kind: 'del', lineNumber: 12, text: '旧一'},
    {kind: 'del', lineNumber: 13, text: '旧二'},
    {kind: 'add', lineNumber: 12, text: '新一'},
  ]);
});

test('增删不均匀时行号不会整体错位', () => {
  // 中间删两行再加一行：上下文行的新行号必须比旧行号少 1，靠下标硬推必然错。
  const result = edit({type: 'REPLACE', oldText: 'a\nx\ny\nb', newText: 'a\nz\nb'}, 1, 1);
  assert.deepEqual(
    (result?.lines ?? []).map(line => `${line.kind}@${line.lineNumber}:${line.text}`),
    ['context@1:a', 'del@2:x', 'del@3:y', 'add@2:z', 'context@3:b'],
  );
});

test('DELETE 忽略模型多传的 newText，不凭空长出绿色新增行', () => {
  const result = edit({type: 'DELETE', oldText: 'a\nb', newText: 'a\nb\nc'}, 5, 0);
  assert.deepEqual(changes(result), ['del:a', 'del:b']);
});

test('INSERT_* 忽略模型多传的 oldText，不凭空长出红色删除行', () => {
  const result = edit({type: 'INSERT_BEFORE', anchor: 'x', oldText: 'a\nb', newText: 'x\ny'}, 0, 5);
  assert.deepEqual(changes(result), ['add:x', 'add:y']);
});

test('write_file 新建文件按单侧新增渲染', () => {
  const create = buildMutationDiff({toolName: 'write_file', query: JSON.stringify({type: 'CREATE', content: 'x\ny'}), newStartLine: 1});
  assert.deepEqual(create?.lines, [
    {kind: 'add', lineNumber: 1, text: 'x'},
    {kind: 'add', lineNumber: 2, text: 'y'},
  ]);
  assert.equal(create?.note, null);
  assert.equal(create?.patchTarget, null, '全量入参自己就能自证，不需要现取');
});

test('write_file 非新建时正文必须现取，不把整份 content 抹成新增', () => {
  // 改一行、甚至内容原样写回，本地都只能看到「新全文」；抹成整块绿就是编数据。
  const override = buildMutationDiff({
    toolName: 'write_file',
    query: JSON.stringify({type: 'OVERRIDE', content: 'x'}),
    newStartLine: 1,
    executionId: 'e1',
    recordId: 'r1',
  });
  assert.deepEqual(override?.lines, []);
  assert.deepEqual(override?.patchTarget, {executionId: 'e1', recordId: 'r1'});
  assert.equal(override?.note, null, '有定位就不先给「取不到」的结论');
});

test('write_file 非新建且缺记录定位时只给说明，不伪造正文', () => {
  const result = buildMutationDiff({toolName: 'write_file', query: JSON.stringify({type: 'APPEND', content: 'x'})});
  assert.deepEqual(result?.lines, []);
  assert.equal(result?.patchTarget, null);
  assert.equal(result?.note, 'full-rewrite');
});

test('记录自身差异按 hunk 行号渲染，不靠起始行硬推', () => {
  const unified = [
    '--- demo.ts',
    '+++ demo.ts',
    '@@ -5,4 +5,3 @@',
    ' keep',
    '-old1',
    '-old2',
    '+new1',
    ' tail',
    '@@ -20,2 +19,3 @@',
    ' a',
    '+b',
    '+c',
  ].join('\n');
  const result = buildPatchDiff(unified);
  assert.deepEqual(result?.lines, [
    {kind: 'context', lineNumber: 5, text: 'keep'},
    {kind: 'del', lineNumber: 6, text: 'old1'},
    {kind: 'del', lineNumber: 7, text: 'old2'},
    {kind: 'add', lineNumber: 6, text: 'new1'},
    {kind: 'context', lineNumber: 7, text: 'tail'},
    {kind: 'separator', lineNumber: null, text: '···'},
    {kind: 'context', lineNumber: 19, text: 'a'},
    {kind: 'add', lineNumber: 20, text: 'b'},
    {kind: 'add', lineNumber: 21, text: 'c'},
  ]);
});

test('原样写回的空差异不画空块，也不当成取不到', () => {
  // 内容没变时实现本来就不会产出 hunk：头部也是 +0 −0，正文必须什么都没有。
  assert.equal(buildPatchDiff('--- a/x.ts\n+++ b/x.ts\n'), null);
});

test('交替增删时旧行号只由删除行与上下文行推进', () => {
  // 新增行在旧文件里没有对应行：若它也让旧行号前进，后面删除行的行号会被越推越远。
  const unified = [
    '--- a/x.ts',
    '+++ b/x.ts',
    '@@ -10,4 +10,4 @@',
    '-old A',
    '+new A',
    '-old B',
    '+new B',
    ' keep1',
    ' keep2',
  ].join('\n');
  assert.deepEqual(buildPatchDiff(unified)?.lines, [
    {kind: 'del', lineNumber: 10, text: 'old A'},
    {kind: 'add', lineNumber: 10, text: 'new A'},
    {kind: 'del', lineNumber: 11, text: 'old B'},
    {kind: 'add', lineNumber: 11, text: 'new B'},
    {kind: 'context', lineNumber: 12, text: 'keep1'},
    {kind: 'context', lineNumber: 13, text: 'keep2'},
  ]);
});

test('空差异返回 null，不画一块空正文', () => {
  assert.equal(buildPatchDiff(''), null);
  assert.equal(buildPatchDiff('--- a\n+++ a\n'), null);
});

test('末尾换行不算内容差异，CRLF 等价', () => {
  assert.equal(changes(edit({type: 'REPLACE', oldText: 'a\r\nb\r\n', newText: 'a\nb'}, 1, 1)).length, 0);
  assert.equal(changes(edit({type: 'REPLACE', oldText: 'a\nb', newText: 'a\nb\n'}, 1, 1)).length, 0);
});

test('缺行号区间时行号为 null，不编造', () => {
  assert.deepEqual(edit({type: 'REPLACE', oldText: '旧', newText: '新'})?.lines, [
    {kind: 'del', lineNumber: null, text: '旧'},
    {kind: 'add', lineNumber: null, text: '新'},
  ]);
});

test('没有可渲染文本时返回 null，绝不伪造空 diff', () => {
  assert.equal(edit({type: 'REPLACE', oldText: '', newText: ''}), null);
  assert.equal(buildMutationDiff({toolName: 'edit_file', query: 'not-json'}), null);
  assert.equal(buildMutationDiff({toolName: 'edit_file', query: undefined}), null);
  assert.equal(buildMutationDiff({toolName: 'write_file', query: '{"type":"CREATE","content":""}'}), null);
});

test('超过行数上限时放弃逐行渲染，只留说明', () => {
  const big = Array.from({length: MAX_RENDERED_DIFF_LINES + 1}, (_, index) => `line${index}`).join('\n');
  const result = edit({type: 'REPLACE', oldText: big, newText: `${big}\nextra`}, 1, 1);
  assert.equal(result?.note, 'oversize');
  assert.equal(result?.lines.length, 0, '超限时不铺 DOM，逐行内容去文件预览看');
});

test('多锚点 edits 按块渲染并附带每块真实行号与分隔行', () => {
  const result = buildMutationDiff({
    toolName: 'edit_file',
    query: JSON.stringify({
      path: 'demo.ts',
      edits: [
        {type: 'INSERT_BEFORE', anchor: 'a', newText: 'head\n'},
        {type: 'REPLACE', oldText: 'old1\nold2', newText: 'new1'},
        {type: 'DELETE', oldText: 'gone'},
      ],
    }),
    editRanges: [
      {oldStartLine: 0, oldEndLine: 0, newStartLine: 1, newEndLine: 1},
      {oldStartLine: 5, oldEndLine: 6, newStartLine: 6, newEndLine: 6},
      {oldStartLine: 10, oldEndLine: 10, newStartLine: 0, newEndLine: 0},
    ],
  });

  assert.deepEqual(result?.lines, [
    {kind: 'add', lineNumber: 1, text: 'head'},
    {kind: 'separator', lineNumber: null, text: '···'},
    {kind: 'del', lineNumber: 5, text: 'old1'},
    {kind: 'del', lineNumber: 6, text: 'old2'},
    {kind: 'add', lineNumber: 6, text: 'new1'},
    {kind: 'separator', lineNumber: null, text: '···'},
    {kind: 'del', lineNumber: 10, text: 'gone'},
  ]);
});

test('单元素 edits 缺 editRanges 时回退外层行号', () => {
  const result = buildMutationDiff({
    toolName: 'edit_file',
    query: JSON.stringify({
      path: 'demo.ts',
      edits: [{type: 'REPLACE', oldText: 'x', newText: 'y'}],
    }),
    oldStartLine: 8,
    newStartLine: 8,
  });
  assert.deepEqual(result?.lines, [
    {kind: 'del', lineNumber: 8, text: 'x'},
    {kind: 'add', lineNumber: 8, text: 'y'},
  ]);
});

test('多锚点累计行数超限时整体降级为 oversize', () => {
  const half = Array.from({length: MAX_RENDERED_DIFF_LINES / 2 + 1}, (_, i) => `l${i}`).join('\n');
  const result = buildMutationDiff({
    toolName: 'edit_file',
    query: JSON.stringify({
      path: 'demo.ts',
      edits: [
        {type: 'DELETE', oldText: half},
        {type: 'INSERT_AFTER', anchor: 'x', newText: half},
      ],
    }),
  });
  assert.equal(result?.note, 'oversize');
  assert.deepEqual(result?.lines, []);
});

test('编辑类型认 Schema 主字段 op，且不区分大小写', () => {
  // 后端下发的 Schema 主字段就是 op（type 只是 @JsonAlias），枚举解析也不区分大小写。
  // 只认 type 时这里会把模型多传的 newText 当真，凭空长出一条绿色新增行。
  assert.deepEqual(changes(edit({op: 'DELETE', oldText: 'a\nb', newText: 'a\nb\nc'}, 5, 0)), ['del:a', 'del:b']);
  assert.deepEqual(changes(edit({op: 'delete', oldText: 'a\nb', newText: 'a\nb\nc'}, 5, 0)), ['del:a', 'del:b']);
  assert.deepEqual(changes(edit({op: 'INSERT_BEFORE', anchor: 'x', oldText: 'a\nb', newText: 'x\ny'}, 0, 5)),
    ['add:x', 'add:y']);
});

test('INSERT_AFTER 贴着锚点行尾插入时，开头的空行不占一行', () => {
  // 模型按工具说明写 anchor: "anchor"、newText: "\nnew\nlines"：开头那个换行只给锚点行收了尾，
  // 不是新的一行。照原样渲染会在锚点行号上画一条空的绿色新增行，且比头部 +N 多一行。
  const result = buildMutationDiff({
    toolName: 'edit_file',
    query: JSON.stringify({
      path: 'demo.txt',
      edits: [{op: 'INSERT_AFTER', anchor: 'anchor', newText: '\nnew\nlines'}],
    }),
    editRanges: [{oldStartLine: 0, oldEndLine: 0, newStartLine: 2, newEndLine: 4}],
  });
  assert.deepEqual(result?.lines, [
    {kind: 'add', lineNumber: 3, text: 'new'},
    {kind: 'add', lineNumber: 4, text: 'lines'},
  ]);
});

test('锚点自己以换行结尾时，插入文本的首行就是完整的新行', () => {
  // 插入点落在行首，开头那个空行是真实存在的空行，必须原样保留。
  const result = buildMutationDiff({
    toolName: 'edit_file',
    query: JSON.stringify({
      path: 'demo.txt',
      edits: [{op: 'INSERT_AFTER', anchor: 'anchor\n', newText: '\nnew'}],
    }),
    editRanges: [{oldStartLine: 0, oldEndLine: 0, newStartLine: 3, newEndLine: 4}],
  });
  assert.deepEqual(result?.lines, [
    {kind: 'add', lineNumber: 3, text: ''},
    {kind: 'add', lineNumber: 4, text: 'new'},
  ]);
});

test('INSERT_AFTER 带 CRLF 开头时同样剥离锚点收尾换行，缺行号时不编造 1', () => {
  const crlf = buildMutationDiff({
    toolName: 'edit_file',
    query: JSON.stringify({
      path: 'demo.txt',
      edits: [{op: 'INSERT_AFTER', anchor: 'anchor', newText: '\r\nnew\r\nlines'}],
    }),
    editRanges: [{oldStartLine: 0, oldEndLine: 0, newStartLine: 2, newEndLine: 4}],
  });
  assert.deepEqual(crlf?.lines, [
    {kind: 'add', lineNumber: 3, text: 'new'},
    {kind: 'add', lineNumber: 4, text: 'lines'},
  ]);

  const missingLine = buildMutationDiff({
    toolName: 'edit_file',
    query: JSON.stringify({
      path: 'demo.txt',
      edits: [{op: 'INSERT_AFTER', anchor: 'anchor', newText: '\nnew\nlines'}],
    }),
    editRanges: [{oldStartLine: 0, oldEndLine: 0, newStartLine: 0, newEndLine: 0}],
  });
  assert.deepEqual(missingLine?.lines, [
    {kind: 'add', lineNumber: null, text: 'new'},
    {kind: 'add', lineNumber: null, text: 'lines'},
  ]);
});
