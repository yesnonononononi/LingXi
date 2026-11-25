import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));

test('围栏代码块的前景色必须与恒深底色配套', () => {
  const markdownSrc = fs.readFileSync(path.resolve(__dirname, '../src/utils/markdown.ts'), 'utf8');
  const styleSrc = fs.readFileSync(path.resolve(__dirname, '../src/styles/markdown.css'), 'utf8');

  // 1. 围栏外框恒深（theme/tokens.ts 的 code-block-bg 亮色主题下也是深底），
  //    所以着色主题必须写死深色：跟着应用主题走会在浅色主题下用 github-light 深字写进深底。
  assert.match(
    markdownSrc,
    /function renderFence\(md: Md, code: string, info: string\): string \{/,
    'renderFence 不得再接收 isDark：围栏着色与底色绑定，与应用主题无关'
  );
  assert.match(
    markdownSrc,
    /highlightCodeSync\(code, language, true\)/,
    '围栏必须固定用深色主题着色（github-dark），浅色主题下也一样'
  );

  // 2. shiki 只给识别出的 token 上色，纯文本回退与空白片段靠 CSS 兜住；
  //    兜底色不能继承正文（--lx-text-primary 在浅色主题里是深色）。
  const rule = /\.markdown-body pre code \{[\s\S]*?\}/.exec(styleSrc)?.[0] ?? '';
  assert.ok(rule, '必须存在 .markdown-body pre code 规则');
  assert.match(
    rule,
    /color:\s*var\(--lx-code-block-ink,\s*#[0-9a-f]{6}\)/,
    'pre code 必须显式声明配套前景色，不能继承正文颜色'
  );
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
    /return renderFence\(md, token\.content, token\.info\)/,
    '非 mermaid 围栏必须直接产出完整结构'
  );
});
