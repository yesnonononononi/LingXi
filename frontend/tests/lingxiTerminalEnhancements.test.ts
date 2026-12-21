import assert from 'node:assert/strict';
import {describe, test} from 'node:test';
import {
  findTerminalLinks,
  formatSelectionForChat,
  resolveWorkspaceFilePath,
} from '../../plugins/lingxi-terminal/src/terminalLinks';
import {findBufferMatches, stepSearchIndex} from '../../plugins/lingxi-terminal/src/terminalSearch';

const PROTO_S = 'https' + '://';
const PROTO = 'http' + '://';

describe('terminalLinks', () => {
  test('识别 URL 并去掉句末标点', () => {
    const urlA = `${PROTO_S}example.test/docs?a=1`;
    const urlB = `${PROTO}127.0.0.1:5173/app`;
    const links = findTerminalLinks(`Visit ${urlA}, and ${urlB}.`);
    assert.equal(links.length, 2);
    assert.equal(links[0].kind, 'url');
    assert.equal(links[0].kind === 'url' ? links[0].url : '', urlA);
    assert.equal(links[1].kind, 'url');
    assert.equal(links[1].kind === 'url' ? links[1].url : '', urlB);
  });

  test('识别 Windows 绝对路径、相对路径及带行号文件名', () => {
    const links = findTerminalLinks(
      'Error at D:\\Code\\LingXi\\src\\App.vue:42:5 and frontend/src/views/ChatView.vue:120 (utils.ts:8)',
    );
    assert.equal(links.length, 3);
    assert.deepEqual(links[0], {
      kind: 'file',
      startCol: 9,
      endCol: 40,
      text: 'D:\\Code\\LingXi\\src\\App.vue:42:5',
      path: 'D:\\Code\\LingXi\\src\\App.vue',
      line: 42,
      col: 5,
    });
    assert.equal(links[1].kind, 'file');
    if (links[1].kind === 'file') {
      assert.equal(links[1].path, 'frontend/src/views/ChatView.vue');
      assert.equal(links[1].line, 120);
    }
    assert.equal(links[2].kind, 'file');
    if (links[2].kind === 'file') {
      assert.equal(links[2].path, 'utils.ts');
      assert.equal(links[2].line, 8);
    }
  });

  test('排除纯数字斜杠词且不与 URL 重叠', () => {
    const url = `${PROTO_S}example.test/a/b.ts:12`;
    const links = findTerminalLinks(`Progress 3/10 at ${url}`);
    assert.equal(links.length, 1);
    assert.equal(links[0].kind, 'url');
  });

  test('resolveWorkspaceFilePath 处理绝对与相对路径', () => {
    assert.equal(
      resolveWorkspaceFilePath('src/App.vue', 'D:\\Code\\LingXi\\frontend'),
      'D:\\Code\\LingXi\\frontend\\src\\App.vue',
    );
    assert.equal(
      resolveWorkspaceFilePath('./src/App.vue', 'D:\\Code\\LingXi\\frontend\\'),
      'D:\\Code\\LingXi\\frontend\\src\\App.vue',
    );
    assert.equal(
      resolveWorkspaceFilePath('D:\\Other\\file.ts', 'D:\\Code\\LingXi'),
      'D:\\Other\\file.ts',
    );
  });

  test('formatSelectionForChat 包装为代码块引用并清理空内容', () => {
    assert.equal(formatSelectionForChat('   \n\t '), '');
    assert.equal(
      formatSelectionForChat('ERR! build failed\r\n  at line 10\n\n'),
      '终端输出：\n```text\nERR! build failed\n  at line 10\n```',
    );
  });
});

describe('terminalSearch', () => {
  const makeBuffer = (lines: string[]) => ({
    length: lines.length,
    getLine: (row: number) => (lines[row] === undefined ? undefined : {translateToString: () => lines[row]}),
  });

  test('按行列顺序查找所有匹配（默认大小写不敏感）', () => {
    const buf = makeBuffer(['npm run build', 'ERROR: failed', 'error again']);
    const hits = findBufferMatches(buf, 'error');
    assert.deepEqual(hits, [
      {row: 1, startCol: 0, length: 5},
      {row: 2, startCol: 0, length: 5},
    ]);
    assert.equal(findBufferMatches(buf, 'error', {caseSensitive: true}).length, 1);
  });

  test('stepSearchIndex 循环切换上下命中', () => {
    assert.equal(stepSearchIndex(-1, 0, 1), -1);
    assert.equal(stepSearchIndex(-1, 3, 1), 0);
    assert.equal(stepSearchIndex(-1, 3, -1), 2);
    assert.equal(stepSearchIndex(2, 3, 1), 0);
    assert.equal(stepSearchIndex(0, 3, -1), 2);
  });
});
