/**
 * 代码着色共享内核（主线程与 Web Worker 共用，避免语言表、转义和渲染逻辑分叉）。
 */
import type {LanguageRegistration, ThemedToken} from 'shiki/core';
import {createHighlighterCoreSync} from 'shiki/core';
import {createJavaScriptRegexEngine} from 'shiki/engine/javascript';
import githubLight from 'shiki/themes/github-light.mjs';
import githubDark from 'shiki/themes/github-dark.mjs';

/** shiki 的语法包默认导出的是一组 registration（部分语言拆成多个语法文件）。 */
export type LangLoader = () => Promise<{default: LanguageRegistration[]}>;

/** 扩展名与围栏语言标识共用一张表：两边写的都是 `ts` / `py` / `sh` 这类短标识。 */
export const LANG_ALIASES: Record<string, string> = {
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
export const LANG_LOADERS: Record<string, LangLoader> = {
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

export interface ShikiEngineRuntime {
  registeredLangs: Set<string>;
  preloadLang: (language: string) => Promise<void>;
  renderCode: (code: string, language: string, isDark: boolean) => string;
  renderLines: (normalized: string, language: string, isDark: boolean) => string[];
}

/** 创建一套独立的 shiki 同步引擎运行时（主线程与 Worker 各自实例化一份）。 */
export function createShikiEngineRuntime(): ShikiEngineRuntime {
  const highlighter = createHighlighterCoreSync({
    themes: [githubLight, githubDark],
    langs: [],
    engine: createJavaScriptRegexEngine(),
  });
  const registeredLangs = new Set<string>();
  const loadingLangs = new Map<string, Promise<void>>();

  const syncRegisteredLangs = (): void => {
    for (const name of highlighter.getLoadedLanguages()) registeredLangs.add(name);
  };

  const preloadLang = async (language: string): Promise<void> => {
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
  };

  const renderCode = (code: string, language: string, isDark: boolean): string => (
    highlighter.codeToTokens(code, {lang: language, theme: pickTheme(isDark)})
      .tokens.map(tokensToHtml).join('\n')
  );

  const renderLines = (normalized: string, language: string, isDark: boolean): string[] => {
    const lineCount = countLines(normalized);
    const lines = highlighter.codeToTokens(normalized, {lang: language, theme: pickTheme(isDark)})
      .tokens.map(tokensToHtml);
    // 末尾换行只表示文件结束，不多出一条空行。
    while (lines.length > lineCount) lines.pop();
    return lines;
  };

  return {registeredLangs, preloadLang, renderCode, renderLines};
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
