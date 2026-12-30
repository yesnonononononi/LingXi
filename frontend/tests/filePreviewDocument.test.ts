import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import {fileURLToPath} from 'node:url';
import {isHtmlFile, isMarkdownFile} from '../src/utils/filePreviewDocument.ts';

const __dirname = path.dirname(fileURLToPath(import.meta.url));

test('isMarkdownFile 仅识别 md 与 markdown 后缀（大小写不敏感）', () => {
  assert.equal(isMarkdownFile('README.md'), true);
  assert.equal(isMarkdownFile('docs/guide.markdown'), true);
  assert.equal(isMarkdownFile('CHANGELOG.MD'), true);
  assert.equal(isMarkdownFile('notes.MarkDown '), true);

  assert.equal(isMarkdownFile('index.ts'), false);
  assert.equal(isMarkdownFile('readme.txt'), false);
  assert.equal(isMarkdownFile('md'), false);
  assert.equal(isMarkdownFile('markdown.json'), false);
  assert.equal(isMarkdownFile(''), false);
  assert.equal(isMarkdownFile(null), false);
  assert.equal(isMarkdownFile(undefined), false);
});

test('isHtmlFile 仅识别 html 与 htm 后缀（大小写不敏感）', () => {
  assert.equal(isHtmlFile('index.html'), true);
  assert.equal(isHtmlFile('prototype/demo.HTM'), true);
  assert.equal(isHtmlFile('report.Html '), true);

  assert.equal(isHtmlFile('index.ts'), false);
  assert.equal(isHtmlFile('html'), false);
  assert.equal(isHtmlFile('page.html.bak'), false);
  assert.equal(isHtmlFile(''), false);
  assert.equal(isHtmlFile(null), false);
  assert.equal(isHtmlFile(undefined), false);
});

test('FilePreviewPanel 接入「渲染 / 源码」契约（Markdown 富文本 + HTML 沙箱页面）', () => {
  const panelSrc = fs.readFileSync(
    path.resolve(__dirname, '../src/components/chat/FilePreviewPanel.vue'),
    'utf8'
  );
  assert.match(panelSrc, /import MarkdownRenderer from '\.\/MarkdownRenderer\.vue';/);
  assert.match(panelSrc, /data-testid="file-markdown-preview"/);
  assert.match(panelSrc, /data-testid="file-html-preview"/);
  assert.match(panelSrc, /sandbox="allow-scripts"/);
  assert.match(panelSrc, /data-testid="file-preview-render-btn"/);
  assert.match(panelSrc, /data-testid="file-preview-source-btn"/);
  // 文档预览的数据源是 `activeText`（文本结果）而非裸 `active.data`：图片标签下 `active.data` 不是文本，
  // 面板统一用 `activeText` 收敛「只对文本数据渲染文档」这条判据。
  assert.match(panelSrc, /<MarkdownRenderer[\s\S]*?:content="activeText\.content"[\s\S]*?:is-dark="isDark"/);
});
