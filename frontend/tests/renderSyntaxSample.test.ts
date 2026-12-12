import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import {fileURLToPath} from 'node:url';
import {renderMarkdownHtml} from '../src/utils/markdown.ts';
import {
  LOCAL_FILE_LINE_ATTR,
  LOCAL_FILE_LINK_CLASS,
  LOCAL_FILE_PATH_ATTR,
  LOCAL_IMAGE_FRAME_CLASS,
} from '../src/utils/localFileLink.ts';

const __dirname = path.dirname(fileURLToPath(import.meta.url));

/**
 * 后端 `RenderSyntaxPrompt.SECTION` 里「正确样例」的原文，后端测试断言两边逐字相同。
 *
 * <p>提示词与解析器之间没有仲裁者，只有样例：所以样例必须真的过一遍渲染器，
 * 而不是在后端用正则看一眼「长得像不像」。样例一旦被改成反引号/围栏包裹，这里就得红。
 */
const sample = fs.readFileSync(path.resolve(__dirname, 'fixtures/renderSyntaxSample.md'), 'utf8').trim();

const markdownUse = [...sample.matchAll(/(!?)\[[^\]\n]+\]\(\/[^)\s]+\)/g)];
const imageCount = markdownUse.filter(match => match[1] === '!').length;
const linkCount = markdownUse.length - imageCount;

test('提示词样例：裸写的链接与图片必须渲染成可点组件', () => {
  // 样例本身就是契约：它要是带了反引号，渲染器只会原样输出，模型学到的也就是错形态。
  assert.equal(sample.includes('`'), false, '样例必须是裸写的正文，不得带任何反引号');
  assert.ok(linkCount >= 2 && imageCount === 1, '样例要同时覆盖文件链接与图片，且各至少一处');

  const {html} = renderMarkdownHtml(sample, false, true);
  const links = [...html.matchAll(new RegExp(`class="${LOCAL_FILE_LINK_CLASS}"`, 'g'))];
  assert.equal(links.length, linkCount, '样例里的每条链接都要渲染成文件标签，一条都不能漏');
  assert.equal(
    html.includes(`class="${LOCAL_IMAGE_FRAME_CLASS}"`),
    true,
    '样例里的图片必须渲染成图框，不能退化成普通外链'
  );
  assert.equal(html.includes('<code>['), false, '样例不得被降级成行内代码');

  // 行号随链接一起进到界面上，否则点开只到文件首行
  assert.match(
    html,
    new RegExp(`${LOCAL_FILE_PATH_ATTR}="D:/Code/LingXi/src/main/java/com/summit/dp/workflow/application/scheduled/ScheduledTaskDispatcher\\.java"`)
  );
  assert.match(html, new RegExp(`${LOCAL_FILE_LINE_ATTR}="21"`));
});

test('提示词样例：同样的正文一旦包进反引号就退化成死源码', () => {
  const wrapped = sample.replace(/(!?\[[^\]\n]+\]\(\/[^)\s]+\))/g, '`$1`');
  const {html} = renderMarkdownHtml(wrapped, false, true);

  assert.equal(html.includes(LOCAL_FILE_LINK_CLASS), false, '包进反引号的链接不得被接管成文件标签');
  assert.equal(html.includes(LOCAL_IMAGE_FRAME_CLASS), false, '包进反引号的图片不得被接管成图框');
});
