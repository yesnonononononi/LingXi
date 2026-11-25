/**
 * 预览面板代码着色（唯一实现）。
 *
 * <p>为什么必须整份切片而不是逐行：逐行喂给高亮库时看不见跨行结构（块注释、模板字符串、
 * `.vue` 的 `<script>` 段），一行一行独立解析出来的结果本来就不对。历史实现还把 `.vue`
 * 映射成 `xml` 语法，`<script>` 里的 TS 一个 token 都拿不到——整屏黑字就是这么来的。</p>
 *
 * <p>颜色随主题内联下发，明暗两套不再在 CSS 里各写一遍，也不必和主题包抢选择器优先级。
 * shiki 不进主包：第一次渲染差异时才动态加载核心与语法，按语言分包。</p>
 */
import type {HighlighterCore, LanguageRegistration, ThemedToken} from 'shiki/core';

/** shiki 的语法包默认导出的是一组 registration（部分语言拆成多个语法文件）。 */
type LangLoader = () => Promise<{default: LanguageRegistration[]}>;

/** 扩展名 → shiki 语言 id。只收产品确实会预览的代码类型。 */
const EXT_LANG: Record<string, string> = {
  js: 'javascript', mjs: 'javascript', cjs: 'javascript',
  ts: 'typescript', mts: 'typescript', cts: 'typescript',
  jsx: 'jsx', tsx: 'tsx',
  vue: 'vue',
  java: 'java', kt: 'kotlin', kts: 'kotlin',
  py: 'python', rb: 'ruby', go: 'go', rs: 'rust',
  c: 'c', h: 'c', cpp: 'cpp', hpp: 'cpp', cs: 'csharp',
  html: 'html', xml: 'xml', svg: 'xml',
  css: 'css', scss: 'scss', less: 'less',
  json: 'json', yml: 'yaml', yaml: 'yaml',
  sh: 'bash', bash: 'bash', zsh: 'bash', ps1: 'powershell',
  sql: 'sql', md: 'markdown',
};

/** 语言 → 语法包加载器。键与 EXT_LANG 的取值一一对应，多一个就是死代码。 */
const LANG_LOADERS: Record<string, LangLoader> = {
  javascript: () => import('shiki/langs/javascript.mjs'),
  typescript: () => import('shiki/langs/typescript.mjs'),
  jsx: () => import('shiki/langs/jsx.mjs'),
  tsx: () => import('shiki/langs/tsx.mjs'),
  vue: () => import('shiki/langs/vue.mjs'),
  java: () => import('shiki/langs/java.mjs'),
  kotlin: () => import('shiki/langs/kotlin.mjs'),
  python: () => import('shiki/langs/python.mjs'),
  ruby: () => import('shiki/langs/ruby.mjs'),
  go: () => import('shiki/langs/go.mjs'),
  rust: () => import('shiki/langs/rust.mjs'),
  c: () => import('shiki/langs/c.mjs'),
  cpp: () => import('shiki/langs/cpp.mjs'),
  csharp: () => import('shiki/langs/csharp.mjs'),
  html: () => import('shiki/langs/html.mjs'),
  xml: () => import('shiki/langs/xml.mjs'),
  css: () => import('shiki/langs/css.mjs'),
  scss: () => import('shiki/langs/scss.mjs'),
  less: () => import('shiki/langs/less.mjs'),
  json: () => import('shiki/langs/json.mjs'),
  yaml: () => import('shiki/langs/yaml.mjs'),
  bash: () => import('shiki/langs/bash.mjs'),
  powershell: () => import('shiki/langs/powershell.mjs'),
  sql: () => import('shiki/langs/sql.mjs'),
  markdown: () => import('shiki/langs/markdown.mjs'),
};

const THEME_LIGHT = 'github-light';
const THEME_DARK = 'github-dark';

let highlighterPromise: Promise<HighlighterCore> | undefined;

async function ensureHighlighter(): Promise<HighlighterCore> {
  highlighterPromise ??= (async () => {
    const [{createHighlighterCore}, {createJavaScriptRegexEngine}] = await Promise.all([
      import('shiki/core'),
      import('shiki/engine/javascript'),
    ]);
    return createHighlighterCore({
      // JS 正则引擎免掉 oniguruma wasm：桌面端从 file:// 载 wasm 还要额外处理路径与 CSP。
      engine: createJavaScriptRegexEngine(),
      themes: [import('shiki/themes/github-light.mjs'), import('shiki/themes/github-dark.mjs')],
      langs: [],
    });
  })();
  return highlighterPromise;
}

/** 文件名 → shiki 语言 id；未知返回空串，调用方按纯文本渲染（不装载任何语法）。 */
export function resolveCodeLang(fileName: string): string {
  const matched = /\.([a-z0-9_-]+)$/.exec(fileName.toLowerCase());
  return (matched && EXT_LANG[matched[1]!]) || '';
}

/**
 * 整份代码 → 逐行 HTML（带内联颜色的 `<span>`），行数与入参完全一致，可直接给 `v-html`。
 *
 * <p>行数一致是调用方的对齐前提：差异视图按行取用，多一行少一行都会把颜色错到别行上。</p>
 */
export async function highlightCodeLines(code: string, language: string, isDark: boolean): Promise<string[]> {
  const normalized = code.replace(/\r\n/g, '\n');
  const loader = LANG_LOADERS[language];
  if (!loader) return plainLines(normalized);
  const lineCount = countLines(normalized);
  const highlighter = await ensureHighlighter();
  await highlighter.loadLanguage(loader);
  const tokens = highlighter.codeToTokens(normalized, {
    lang: language,
    theme: isDark ? THEME_DARK : THEME_LIGHT,
  }).tokens;
  const lines = tokens.map(tokensToHtml);
  // 末尾换行只表示文件结束，不多出一条空行。
  while (lines.length > lineCount) lines.pop();
  return lines;
}

/** 纯文本兜底：不着色，但内容与行数照旧。 */
export function plainLines(code: string): string[] {
  const normalized = code.replace(/\r\n/g, '\n');
  const lines = normalized.split('\n');
  if (lines.length > 1 && lines[lines.length - 1] === '') lines.pop();
  return lines.map(escapeCodeHtml);
}

/** 单个片段转义：`v-html` 是唯一出口，转义统一走这里，不要各处手写。 */
export function escapeCodeHtml(text: string): string {
  return text
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;');
}

function countLines(code: string): number {
  const lines = code.split('\n');
  if (lines.length > 1 && lines[lines.length - 1] === '') lines.pop();
  return lines.length;
}

function tokensToHtml(tokens: ThemedToken[]): string {
  return tokens.map(token => {
    const style = resolveTokenStyle(token);
    const text = escapeCodeHtml(token.content);
    return style ? `<span style="${style}">${text}</span>` : text;
  }).join('');
}

/** shiki 的 fontStyle 是位掩码：1 斜体 / 2 粗体 / 4 下划线。 */
function resolveTokenStyle(token: ThemedToken): string {
  const declarations: string[] = [];
  if (token.color) declarations.push(`color:${token.color}`);
  if (token.fontStyle) {
    if (token.fontStyle & 1) declarations.push('font-style:italic');
    if (token.fontStyle & 2) declarations.push('font-weight:600');
    if (token.fontStyle & 4) declarations.push('text-decoration:underline');
  }
  return declarations.join(';');
}
