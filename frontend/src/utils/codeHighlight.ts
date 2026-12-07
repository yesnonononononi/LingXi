/**
 * 代码着色（全项目唯一真源）。
 *
 * <p>为什么整份切片而不是逐行：逐行喂高亮库时看不见跨行结构（块注释、模板字符串、
 * `.vue` 的 `<script>` 段），一行一行独立解析出来的结果本来就不对。历史实现还把 `.vue`
 * 映射成 `xml` 语法，`<script>` 里的 TS 一个 token 都拿不到——整屏黑字就是这么来的。</p>
 *
 * <p>为什么是「同步渲染 + 异步注册语法」：Markdown 围栏的 `highlight` 回调只能是同步的，
 * 变成异步就等于把整块代码从流式逐字显现里摘出去。所以引擎同步、语法包异步：
 * 语言没注册时先出纯文本并把语言登记下来，注册完重渲染一次就上色。</p>
 *
 * <p>颜色随主题内联下发（github-light / github-dark），调用方不再维护手写的 token 配色表，
 * 也不必和主题包抢选择器优先级。</p>
 */
import type {LanguageRegistration, ThemedToken} from 'shiki/core';
import {createHighlighterCoreSync} from 'shiki/core';
import {createJavaScriptRegexEngine} from 'shiki/engine/javascript';
import githubLight from 'shiki/themes/github-light.mjs';
import githubDark from 'shiki/themes/github-dark.mjs';

/** shiki 的语法包默认导出的是一组 registration（部分语言拆成多个语法文件）。 */
type LangLoader = () => Promise<{default: LanguageRegistration[]}>;

/** 扩展名与围栏语言标识共用一张表：两边写的都是 `ts` / `py` / `sh` 这类短标识。 */
const LANG_ALIASES: Record<string, string> = {
  js: 'javascript', mjs: 'javascript', cjs: 'javascript', javascript: 'javascript',
  ts: 'typescript', mts: 'typescript', cts: 'typescript', typescript: 'typescript',
  jsx: 'jsx', tsx: 'tsx',
  vue: 'vue',
  java: 'java', kt: 'kotlin', kts: 'kotlin', kotlin: 'kotlin',
  py: 'python', python: 'python', rb: 'ruby', ruby: 'ruby', go: 'go', rs: 'rust', rust: 'rust',
  c: 'c', h: 'c', cpp: 'cpp', hpp: 'cpp', cs: 'csharp', csharp: 'csharp',
  html: 'html', xml: 'xml', svg: 'xml',
  css: 'css', scss: 'scss', less: 'less',
  json: 'json', yml: 'yaml', yaml: 'yaml',
  sh: 'bash', bash: 'bash', zsh: 'bash', shell: 'bash', console: 'bash',
  ps1: 'powershell', powershell: 'powershell',
  sql: 'sql', md: 'markdown', markdown: 'markdown',
};

/** 语言 → 语法包加载器。键与 LANG_ALIASES 的取值一一对应，多一个就是死代码。 */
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

/**
 * 唯一的引擎实例。
 *
 * <p>同步版是因为 Markdown 围栏必须同步出结果；`createJavaScriptRegexEngine` 免掉 oniguruma wasm，
 * 桌面端从 file:// 载 wasm 还要额外处理路径与 CSP。主题体积极小，随引擎一起进主包。</p>
 */
const highlighter = createHighlighterCoreSync({
  themes: [githubLight, githubDark],
  langs: [],
  engine: createJavaScriptRegexEngine(),
});

/** 已注册语言；shiki 的语言 id 与别名都记，省掉重复 import。 */
const registeredLangs = new Set<string>();
/** 正在加载的语言：同一个语言并发请求只加载一次。 */
const loadingLangs = new Map<string, Promise<void>>();
/** 围栏着色结果缓存上限：一个代码块一条，够覆盖一屏对话。 */
const MAX_FENCE_CACHE = 128;
const fenceCache = new Map<string, string>();

/** 因语法未就绪而退化成纯文本的语言：只在一次渲染的捕获作用域内收集（见 capturePendingCodeLangs）。 */
let pendingSink: Set<string> | null = null;

/**
 * 在一次渲染外面开一个「待加载语言」捕获作用域。
 *
 * <p>为什么不是全局集合 + take 走：那样多个渲染器会互相抢。谁先把集合取空谁才拿到补渲染的机会，
 * 另一个渲染器在语法注册完成前渲染出的纯文本就永远不会更新（表现为代码块永久没有颜色）。
 * 捕获作用域把「本次渲染需要哪些语言」和渲染结果绑在一起，调用方各管各的。</p>
 *
 * <p>渲染本身是同步的，作用域内不会交叉执行；嵌套调用靠 previous 还原，不会串到外层。</p>
 */
export function capturePendingCodeLangs<T>(run: () => T): {result: T; pending: string[]} {
  const previous = pendingSink;
  const sink = new Set<string>();
  pendingSink = sink;
  try {
    return {result: run(), pending: [...sink]};
  } finally {
    pendingSink = previous;
  }
}

function syncRegisteredLangs(): void {
  for (const name of highlighter.getLoadedLanguages()) registeredLangs.add(name);
}

/** 异步注册语法。返回的 Promise 只在调用方需要「等它就绪再重渲染」时才用得上。 */
export async function preloadCodeLang(language: string): Promise<void> {
  if (!language || registeredLangs.has(language)) return;
  const loader = LANG_LOADERS[language];
  if (!loader) return;
  const running = loadingLangs.get(language);
  if (running) return running;
  const task = loader()
    .then(module => {
      highlighter.loadLanguageSync(module.default);
      syncRegisteredLangs();
    })
    .finally(() => loadingLangs.delete(language));
  loadingLangs.set(language, task);
  return task;
}

/** 文件名 → shiki 语言 id；未知返回空串，调用方按纯文本渲染。 */
export function resolveCodeLang(fileName: string): string {
  const matched = /\.([a-z0-9_-]+)$/.exec(fileName.toLowerCase());
  return (matched && LANG_ALIASES[matched[1]!]) || '';
}

/** 围栏语言标识（`ts`、`sh`、`Python`、`js title="x"`）→ shiki 语言 id；认不出返回空串。 */
export function resolveFenceLang(info: string): string {
  const tag = info.trim().split(/\s+/)[0]?.toLowerCase() ?? '';
  return LANG_ALIASES[tag] ?? '';
}

/**
 * 同步着色，供 Markdown 围栏使用。
 *
 * <p>语言还没注册时返回转义纯文本，并把语言登记进待加载集合 —— 首帧不闪空白，
 * 加载完调用方重渲染一次就带上颜色。</p>
 */
export function highlightCodeSync(code: string, language: string, isDark: boolean): string {
  const normalized = code.replace(/\r\n/g, '\n');
  if (!language || !registeredLangs.has(language)) {
    if (language && LANG_LOADERS[language]) pendingSink?.add(language);
    return escapeCodeHtml(normalized);
  }
  // 流式渲染每帧都会把整篇文档重渲染一遍，围栏回调自然每帧都进来：没有缓存就等于每个 Token
  // 重跑一次整块语法分析。缓存按 (主题, 语言, 代码) 命中，超出上限丢最老的。
  const key = `${isDark ? 'd' : 'l'}|${language}|${normalized}`;
  const cached = fenceCache.get(key);
  if (cached !== undefined) {
    fenceCache.delete(key);
    fenceCache.set(key, cached);
    return cached;
  }
  const html = renderCode(normalized, language, isDark);
  if (fenceCache.size >= MAX_FENCE_CACHE) {
    const oldest = fenceCache.keys().next().value;
    if (oldest !== undefined) fenceCache.delete(oldest);
  }
  fenceCache.set(key, html);
  return html;
}

/** 真正执行语法分析的地方；缓存命中时不会走到这里。 */
function renderCode(code: string, language: string, isDark: boolean): string {
  return highlighter.codeToTokens(code, {lang: language, theme: pickTheme(isDark)})
    .tokens.map(tokensToHtml).join('\n');
}

/**
 * 整份代码 → 逐行 HTML（带内联颜色的 `<span>`），行数与入参完全一致，可直接逐行 `v-html`。
 *
 * <p>行数一致是调用方的对齐前提：差异视图按行取用，多一行少一行都会把颜色错到别行上。</p>
 */
export async function highlightCodeLines(code: string, language: string, isDark: boolean): Promise<string[]> {
  const normalized = code.replace(/\r\n/g, '\n');
  await preloadCodeLang(language);
  if (!language || !registeredLangs.has(language)) return plainLines(normalized);
  const lineCount = countLines(normalized);
  const lines = highlighter.codeToTokens(normalized, {lang: language, theme: pickTheme(isDark)})
    .tokens.map(tokensToHtml);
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

function pickTheme(isDark: boolean): string {
  return isDark ? THEME_DARK : THEME_LIGHT;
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
