import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));

test('围栏代码块的着色主题必须与应用主题同源', () => {
  const markdownSrc = fs.readFileSync(path.resolve(__dirname, '../src/utils/markdown.ts'), 'utf8');
  const styleSrc = fs.readFileSync(path.resolve(__dirname, '../src/styles/markdown.css'), 'utf8');

  // 1. shiki 把颜色内联进 HTML，着色主题只能在渲染时决定；外框底色 --lx-code-block-bg 随主题分叉
  //    （暗色深底 + github-dark、亮色浅底 + github-light），所以着色必须跟着 isDark 走。
  //    任何一侧写死，都会在另一侧把深字写进深底或浅字写进浅底。
  assert.match(
    markdownSrc,
    /function renderFence\(md: Md, code: string, info: string, isDark: boolean\): string \{/,
    'renderFence 必须接收 isDark：着色结果内联颜色，只能跟主题走'
  );
  assert.match(
    markdownSrc,
    /highlightCodeSync\(code, language, isDark\)/,
    '围栏着色主题必须跟随 isDark，与外框底色同一套明暗'
  );
  assert.doesNotMatch(
    markdownSrc,
    /highlightCodeSync\(code, language, true\)/,
    '围栏不得写死深色着色：亮色主题下那是 github-light 的浅字写进浅底'
  );

  // 2. shiki 只给识别出的 token 上色，纯文本回退与空白片段靠 CSS 兜住；
  //    兜底色必须取与外框底色同组的 --lx-code-text（它随主题分叉），不能继承正文颜色。
  const rule = /\.markdown-body pre code \{[\s\S]*?\}/.exec(styleSrc)?.[0] ?? '';
  assert.ok(rule, '必须存在 .markdown-body pre code 规则');
  assert.match(
    rule,
    /color:\s*var\(--lx-code-text\)/,
    'pre code 必须显式声明配套前景色（--lx-code-text），不能继承正文颜色'
  );
});

test('待加载语言跟着单次渲染走，不能被别的渲染器抢走', () => {
  const highlightSrc = fs.readFileSync(path.resolve(__dirname, '../src/utils/codeHighlight.ts'), 'utf8');
  const markdownSrc = fs.readFileSync(path.resolve(__dirname, '../src/utils/markdown.ts'), 'utf8');
  const rendererSrc = fs.readFileSync(path.resolve(__dirname, '../src/components/chat/MarkdownRenderer.vue'), 'utf8');

  // 全局集合 + take 走的写法会让多个渲染器互相抢：谁先把集合取空谁才补渲染，
  // 另一个在语法注册完成前渲染出的纯文本永久停在灰色上（实机表现：代码块没有语法配色）。
  assert.match(highlightSrc, /export function capturePendingCodeLangs/, '待加载语言必须按渲染作用域捕获');
  assert.doesNotMatch(highlightSrc, /export function takePendingCodeLangs/, '全局掠夺式出口不得复活');
  assert.match(markdownSrc, /capturePendingCodeLangs\(/, '渲染入口必须用捕获作用域包住 md.render');
  assert.match(rendererSrc, /document\.pendingLangs/, '补渲染的触发条件必须取自本次渲染结果');
});

test('历史消息挂载即完整时也必须主动消费一次待加载语言', () => {
  const rendererSrc = fs.readFileSync(path.resolve(__dirname, '../src/components/chat/MarkdownRenderer.vue'), 'utf8');

  // watch 不是 immediate：注册时那次求值就产出了带 pendingLangs 的缓存文档，模板随后读同一份缓存，
  // computed 不再变化 → watch 永不触发。非流式历史消息因此永久停在纯文本（实机表现就是「代码块全灰」）。
  assert.match(
    rendererSrc,
    /onMounted\(\(\) => ensureCodeLangs\(markdownDocument\.value\)\)/,
    '挂载时必须主动消费一次待加载语言，不能只依赖 watch'
  );
  assert.match(rendererSrc, /watch\(markdownDocument, ensureCodeLangs\)/, '流式变化仍要触发补色');
  assert.doesNotMatch(rendererSrc, /takePendingCodeLangs/, '全局掠夺式出口不得复活');
});

test('围栏结构由 fence 规则独占，不能被 markdown-it 再包一层', () => {
  const markdownSrc = fs.readFileSync(path.resolve(__dirname, '../src/utils/markdown.ts'), 'utf8');

  // markdown-it 只对「以 <pre 开头」的 highlight 返回值放行，别的返回值会被再包一层 pre>code。
  // 一旦回退成 highlight 回调，代码块就成了 pre>code>div.content-block>pre>code：
  // 外层 pre 的内边距与内层外框叠加，整块看着又宽又偏。
  assert.doesNotMatch(
    markdownSrc,
    /highlight:\s*\(code/,
    '围栏必须由 fence 规则独占产出，不能再用 highlight 回调'
  );
  assert.match(markdownSrc, /renderer\.rules\.fence = \(tokens/, 'fence 规则必须被接管');
  assert.match(
    markdownSrc,
    /return renderFence\(md, token\.content, token\.info, isDark\)/,
    '非 mermaid 围栏必须直接产出完整结构，并把主题透传下去'
  );
});
