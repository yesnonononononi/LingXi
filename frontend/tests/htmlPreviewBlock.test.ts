import test from 'node:test';
import assert from 'node:assert/strict';
import {
  DEFAULT_HTML_PREVIEW_HEIGHT,
  HTML_PREVIEW_INDEX_ATTR,
  MAX_HTML_PREVIEW_HEIGHT,
  MIN_HTML_PREVIEW_HEIGHT,
  parseHtmlPreviewBlock,
} from '../src/utils/htmlPreviewBlock.ts';
import {renderMarkdownHtml} from '../src/utils/markdown.ts';

test('parseHtmlPreviewBlock：解析带前导斜杠的 Windows 绝对路径、标题与高度', () => {
  const spec = parseHtmlPreviewBlock(
    [
      'path: /D:/work/demo.html',
      'title: 交互原型',
      'height: 520',
    ].join('\n'),
    true,
  );
  assert.equal(spec.complete, true);
  assert.equal(spec.errorCode, undefined);
  assert.equal(spec.path, 'D:/work/demo.html');
  assert.equal(spec.title, '交互原型');
  assert.equal(spec.height, 520);
});

test('parseHtmlPreviewBlock：支持反斜杠、引号包裹、POSIX 路径与默认文件名标题', () => {
  const win = parseHtmlPreviewBlock('path: "C:\\Users\\demo\\index.htm"\nheight: 600px', true);
  assert.equal(win.errorCode, undefined);
  assert.equal(win.path, 'C:\\Users\\demo\\index.htm');
  assert.equal(win.title, 'index.htm');
  assert.equal(win.height, 600);

  const posix = parseHtmlPreviewBlock("path: '/tmp/report.html'", true);
  assert.equal(posix.errorCode, undefined);
  assert.equal(posix.path, '/tmp/report.html');
  assert.equal(posix.title, 'report.html');
  assert.equal(posix.height, DEFAULT_HTML_PREVIEW_HEIGHT);
});

test('parseHtmlPreviewBlock：钳位高度并拒绝相对路径、缺失路径、非 HTML 文件', () => {
  assert.equal(parseHtmlPreviewBlock('path: /D:/a.html\nheight: 50', true).height, MIN_HTML_PREVIEW_HEIGHT);
  assert.equal(parseHtmlPreviewBlock('path: /D:/a.html\nheight: 4000', true).height, MAX_HTML_PREVIEW_HEIGHT);
  assert.equal(parseHtmlPreviewBlock('path: /D:/a.html\nheight: invalid', true).height, DEFAULT_HTML_PREVIEW_HEIGHT);

  assert.equal(parseHtmlPreviewBlock('title: 没有路径', true).errorCode, 'missing_path');
  assert.equal(parseHtmlPreviewBlock('path: ./relative.html', true).errorCode, 'invalid_path');
  assert.equal(parseHtmlPreviewBlock('path: /D:/folder/', true).errorCode, 'invalid_path');
  assert.equal(parseHtmlPreviewBlock('path: /D:/script.js', true).errorCode, 'unsupported_ext');
});

test('renderMarkdownHtml：闭合 lx-preview 围栏输出占位节点与完整 spec', () => {
  const md = [
    '下面是生成的原型：',
    '',
    '```lx-preview',
    'path: /D:/x/demo.html',
    'title: 交互原型',
    'height: 420',
    '```',
  ].join('\n');

  const doc = renderMarkdownHtml(md, true, false);
  assert.equal(doc.htmlPreviews.length, 1);
  assert.equal(doc.htmlPreviews[0]?.complete, true);
  assert.equal(doc.htmlPreviews[0]?.path, 'D:/x/demo.html');
  assert.equal(doc.htmlPreviews[0]?.title, '交互原型');
  assert.equal(doc.htmlPreviews[0]?.height, 420);
  assert.ok(doc.html.includes(`<div ${HTML_PREVIEW_INDEX_ATTR}="0"></div>`));
});

test('renderMarkdownHtml：流式未闭合 lx-preview 围栏标记 complete=false，不触发提前渲染', () => {
  const md = [
    '```lx-preview',
    'path: /D:/x/demo.html',
    'title: 还在输出',
  ].join('\n');

  const streamingDoc = renderMarkdownHtml(md, true, false);
  assert.equal(streamingDoc.htmlPreviews.length, 1);
  assert.equal(streamingDoc.htmlPreviews[0]?.complete, false);

  // 非流式（整段消息已结束）时按 complete=true 兜底
  const finishedDoc = renderMarkdownHtml(md, false, false);
  assert.equal(finishedDoc.htmlPreviews[0]?.complete, true);
});
