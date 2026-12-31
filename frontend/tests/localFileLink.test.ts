import { test } from 'node:test';
import assert from 'node:assert/strict';
import {
  LOCAL_FILE_LINE_ATTR,
  LOCAL_FILE_LINE_BADGE_ATTR,
  LOCAL_FILE_LINK_CLASS,
  LOCAL_FILE_PATH_ATTR,
  LOCAL_IMAGE_FRAME_CLASS,
  formatLocalFileLocation,
  mentionsLine,
  parseLocalFileLink,
  resolveRelativePath
} from '../src/utils/localFileLink';
import {renderMarkdownHtml} from '../src/utils/markdown';

test('本地绝对路径链接：盘符路径、前导斜杠写法与行号', () => {
  // 用户/模型最常见的写法：Markdown 里给绝对路径补一个前导斜杠。
  assert.deepEqual(parseLocalFileLink('/D:/Code/LingXi/frontend/src/utils/platform.ts:34'),
    { path: 'D:/Code/LingXi/frontend/src/utils/platform.ts', line: 34 });
  assert.deepEqual(parseLocalFileLink('D:/Code/LingXi/a.md'), { path: 'D:/Code/LingXi/a.md' });
  assert.deepEqual(parseLocalFileLink('/home/summit/a.py:7'), { path: '/home/summit/a.py', line: 7 });
});

test('Windows 反斜杠路径：markdown-it 会百分号编码，解析要还原', () => {
  assert.deepEqual(parseLocalFileLink('C:%5CUsers%5Csummit%5Ca.cjs:34'),
    { path: 'C:\\Users\\summit\\a.cjs', line: 34 });
  assert.deepEqual(parseLocalFileLink('/D:/a%20b/x.cjs:1'), { path: 'D:/a b/x.cjs', line: 1 });
});

test('非本地路径保持普通链接：Web、协议相对、相对路径都不接管', () => {
  for (const href of ['https://example.com/a', 'http://example.com:8080/a', '//example.com/a',
    'mailto:a@b.c', 'src/main/App.java', './a.ts', '', '   ', null, undefined]) {
    assert.equal(parseLocalFileLink(href), undefined, String(href));
  }
});

test('行号必须为正整数：:0 与非法后缀不当作行号', () => {
  assert.deepEqual(parseLocalFileLink('/D:/a.cjs:0'), { path: 'D:/a.cjs' });
  assert.deepEqual(parseLocalFileLink('/D:/a.cjs:'), { path: 'D:/a.cjs:' });
  assert.deepEqual(parseLocalFileLink('/D:/a.cjs:12a'), { path: 'D:/a.cjs:12a' });
});

test('裸百分号不会让整条链接失效', () => {
  assert.deepEqual(parseLocalFileLink('/D:/100%/a.cjs'), { path: 'D:/100%/a.cjs' });
});

test('展示位置与渲染共用同一份类名/属性名，避免两边对不上', () => {
  assert.equal(formatLocalFileLocation({ path: 'D:/a.cjs', line: 34 }), 'D:/a.cjs:34');
  assert.equal(formatLocalFileLocation({ path: 'D:/a.cjs' }), 'D:/a.cjs');
  assert.equal(LOCAL_FILE_LINK_CLASS, 'lx-local-file');
  assert.equal(LOCAL_FILE_PATH_ATTR, 'data-local-file-path');
  assert.equal(LOCAL_FILE_LINE_ATTR, 'data-local-file-line');
  assert.equal(LOCAL_FILE_LINE_BADGE_ATTR, 'data-local-file-line-badge');
});

test('行号徽标：链接文本里已经写了行号就不再补', () => {
  // 模型常见的几种自带写法，都必须算作「已经说了」。
  for (const text of ['预览主进程代码 (line 34)', '第 34 行', '修复位置: 34', 'file.cjs:34']) {
    assert.equal(mentionsLine(text, 34), true, text);
  }
  for (const text of ['预览主进程代码', '第 342 行', '第 3 行', 'line 340']) {
    assert.equal(mentionsLine(text, 34), false, text);
  }
});

/**
 * 渲染期判据只有一条：是绝对路径就成链接，与路径在不在工作区无关。
 *
 * <p>裸空格与裸括号是 CommonMark 链接目的地不允许的写法，而模型写的绝对路径常常就带
 * （Antigravity IDE、Program Files (x86)），这两类必须照样成链接。</p>
 */
test('绝对路径链接：裸空格与裸括号的目的地也渲染成本地文件链接', () => {
  const cases: Array<[string, string, number | undefined]> = [
    ['[代码](/D:/ide/Antigravity IDE/x.js:9)', 'D:/ide/Antigravity IDE/x.js', 9],
    ['[代码](/D:/Program Files (x86)/x.js)', 'D:/Program Files (x86)/x.js', undefined],
    ['[代码](/D:/a%20b/x.js:2)', 'D:/a b/x.js', 2],
    ['[代码](</D:/a b/x.js:2>)', 'D:/a b/x.js', 2],
    ['[代码](/D:/x.js "标题")', 'D:/x.js', undefined]
  ];
  for (const [source, expectedPath, line] of cases) {
    const {html} = renderMarkdownHtml(source, false, false);
    assert.ok(html.includes(`class="${LOCAL_FILE_LINK_CLASS}"`), `必须是文件标签: ${source} -> ${html}`);
    assert.ok(html.includes(`${LOCAL_FILE_PATH_ATTR}="${expectedPath}"`), `路径要还原对: ${source} -> ${html}`);
    assert.equal(
      html.includes(`${LOCAL_FILE_LINE_ATTR}="`),
      line !== undefined,
      `行号该有才有、该无则无: ${source} -> ${html}`
    );
    if (line !== undefined) {
      assert.ok(html.includes(`${LOCAL_FILE_LINE_ATTR}="${line}"`), `行号要对: ${source} -> ${html}`);
    }
  }
});

test('绝对路径图片：裸空格的目的地也渲染成图框，非绝对路径不被接管', () => {
  const image = renderMarkdownHtml('![图](/D:/Program Files/a.png)', false, false).html;
  assert.ok(image.includes(`class="${LOCAL_IMAGE_FRAME_CLASS}"`), image);
  assert.ok(image.includes(`${LOCAL_FILE_PATH_ATTR}="D:/Program Files/a.png"`), image);

  const plain = renderMarkdownHtml('[说明](not a path)', false, false).html;
  assert.equal(plain.includes(LOCAL_FILE_LINK_CLASS), false, plain);
  assert.equal(plain.includes('<a '), false, plain);
});

test('行号区间与目录链接：解析与渲染结果一致', () => {
  assert.deepEqual(
    parseLocalFileLink('/D:/Code/LingXi/frontend/src/utils/markdown.ts:12-28'),
    { path: 'D:/Code/LingXi/frontend/src/utils/markdown.ts', line: 12, endLine: 28 }
  );
  assert.deepEqual(
    parseLocalFileLink('/D:/Code/LingXi/frontend/src/utils/markdown.ts#L16-L38'),
    { path: 'D:/Code/LingXi/frontend/src/utils/markdown.ts', line: 16, endLine: 38 }
  );
  assert.deepEqual(
    parseLocalFileLink('/D:/Code/LingXi/frontend/src/components/chat/'),
    { path: 'D:/Code/LingXi/frontend/src/components/chat/', isDir: true }
  );

  const rangeHtml = renderMarkdownHtml('[实现](/D:/repo/a.ts:12-28)', false, false).html;
  assert.ok(rangeHtml.includes('data-local-file-line="12"'), rangeHtml);
  assert.ok(rangeHtml.includes('data-local-file-line-end="28"'), rangeHtml);
  assert.ok(rangeHtml.includes('data-local-file-line-badge="L12–28"'), rangeHtml);

  const dirHtml = renderMarkdownHtml('[目录](/D:/repo/src/)', false, false).html;
  assert.ok(dirHtml.includes('data-local-file-dir="true"'), dirHtml);
});

test('相对地址按文档目录解析：带协议的、锚点、绝对路径都不接管', () => {
  const base = 'D:/Code/LingXi/README.md';
  assert.equal(resolveRelativePath(base, 'README.en.md'), 'D:/Code/LingXi/README.en.md');
  assert.equal(resolveRelativePath(base, 'frontend/src/assets/lingxi-agent-logo.png'),
    'D:/Code/LingXi/frontend/src/assets/lingxi-agent-logo.png');
  assert.equal(resolveRelativePath(base, './docs/guide.md#quick'), 'D:/Code/LingXi/docs/guide.md');
  assert.equal(resolveRelativePath('D:/repo/docs/guide.md', '../README.md'), 'D:/repo/README.md');
  for (const href of ['https://example.com/a.png', '//example.com/a.png', '#开源协议', '/D:/abs/a.md', 'mailto:a@b.c', '']) {
    assert.equal(resolveRelativePath(base, href), undefined, href);
  }
  // 没有文档位置（聊天正文）就不猜相对路径
  assert.equal(resolveRelativePath(undefined, 'README.en.md'), undefined);
});

test('带文档基路径时：相对链接与图片按文档目录解析，标题写入 GitHub 口径锚点', () => {
  const basePath = 'D:/Code/LingXi/README.md';
  const link = renderMarkdownHtml('[English](README.en.md)', false, false, {basePath}).html;
  assert.ok(link.includes(`${LOCAL_FILE_PATH_ATTR}="D:/Code/LingXi/README.en.md"`), link);
  const image = renderMarkdownHtml('![logo](frontend/src/assets/lingxi-agent-logo.png)', false, false, {basePath}).html;
  assert.ok(image.includes(`${LOCAL_FILE_PATH_ATTR}="D:/Code/LingXi/frontend/src/assets/lingxi-agent-logo.png"`), image);

  // 页内锚点不新开窗口：`#标题` 只能滚到同文档的对应标题
  const heading = renderMarkdownHtml('## 为什么选择 LingXi\n\n[概览](#为什么选择-lingxi)', false, false).html;
  assert.ok(heading.includes('id="为什么选择-lingxi"'), heading);
  assert.equal(heading.includes('target="_blank"'), false, heading);

  // 原始 HTML 不再被当成纯文本转义
  const raw = renderMarkdownHtml('<p align="center">LingXi</p>', false, false).html;
  assert.ok(raw.includes('<p align="center">LingXi</p>'), raw);
});
