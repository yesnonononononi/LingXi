/**
 * 终端输出里的可点击链接识别与聊天引用格式化（纯逻辑，零 DOM 依赖）。
 */

export type TerminalLinkMatch =
  | {
      readonly kind: 'url';
      readonly startCol: number;
      readonly endCol: number;
      readonly text: string;
      readonly url: string;
    }
  | {
      readonly kind: 'file';
      readonly startCol: number;
      readonly endCol: number;
      readonly text: string;
      readonly path: string;
      readonly line?: number;
      readonly col?: number;
    };

const URL_RE = /https?:\/\/[^\s<>"'`)\]]+/g;
const WIN_ABS_PATH_RE = /[A-Za-z]:[\\/][^\s<>"'|?*:]+(?::(\d+)(?::(\d+))?)?/g;
const REL_PATH_RE = /(?<![A-Za-z0-9_/:\\])(?:\.{1,2}[\\/])?[A-Za-z0-9_@.-]+(?:[\\/][A-Za-z0-9_@.-]+)+(?::(\d+)(?::(\d+))?)?(?!\w)/g;
const BARE_FILE_LINE_RE = /(?<![A-Za-z0-9_/:\\])[A-Za-z0-9_.-]+\.(?:[tj]sx?|mjs|cjs|vue|css|scss|html?|json|md|py|rs|java|kt|go|yaml|yml|toml|xml|sql|sh|ps1):(\d+)(?::(\d+))?(?!\w)/g;

const TRAILING_PUNCT_RE = /[.,;:!?]+$/;
const CODE_EXT_RE = /\.(?:[tj]sx?|mjs|cjs|vue|css|scss|less|html?|json|md|txt|log|py|rs|java|kt|go|c|cc|cpp|h|hpp|yaml|yml|toml|xml|sql|sh|bat|cmd|ps1|cjs|env)$/i;

function trimTrailingPunctuation(raw: string): string {
  return raw.replace(TRAILING_PUNCT_RE, '');
}

function overlaps(existing: readonly TerminalLinkMatch[], startCol: number, endCol: number): boolean {
  return existing.some(item => startCol < item.endCol && endCol > item.startCol);
}

function parseLineSuffix(raw: string): {readonly path: string; readonly line?: number; readonly col?: number} {
  const match = /^(.*?):(\d+)(?::(\d+))?$/.exec(raw);
  if (!match) return {path: raw};
  const line = Number(match[2]);
  const col = match[3] ? Number(match[3]) : undefined;
  if (!Number.isFinite(line) || line <= 0) return {path: raw};
  return {
    path: match[1],
    line,
    ...(col != null && Number.isFinite(col) && col > 0 ? {col} : {}),
  };
}

/**
 * 扫描单行终端文本，提取 URL 与可跳转的文件路径（支持 `:line` / `:line:col`）。
 *
 * <p>优先级：URL → Windows 绝对路径 → 含路径分隔符的相对路径 → 带行号后缀的常见源码文件名。</p>
 */
export function findTerminalLinks(lineText: string): TerminalLinkMatch[] {
  if (!lineText) return [];
  const results: TerminalLinkMatch[] = [];

  for (const m of lineText.matchAll(URL_RE)) {
    const startCol = m.index ?? -1;
    if (startCol < 0) continue;
    const cleaned = trimTrailingPunctuation(m[0]);
    if (!cleaned) continue;
    results.push({
      kind: 'url',
      startCol,
      endCol: startCol + cleaned.length,
      text: cleaned,
      url: cleaned,
    });
  }

  for (const m of lineText.matchAll(WIN_ABS_PATH_RE)) {
    const startCol = m.index ?? -1;
    if (startCol < 0) continue;
    const cleaned = trimTrailingPunctuation(m[0]);
    const endCol = startCol + cleaned.length;
    if (!cleaned || overlaps(results, startCol, endCol)) continue;
    const parsed = parseLineSuffix(cleaned);
    if (!parsed.path || parsed.path.length <= 3) continue;
    results.push({
      kind: 'file',
      startCol,
      endCol,
      text: cleaned,
      ...parsed,
    });
  }

  for (const m of lineText.matchAll(REL_PATH_RE)) {
    const startCol = m.index ?? -1;
    if (startCol < 0) continue;
    const cleaned = trimTrailingPunctuation(m[0]);
    const endCol = startCol + cleaned.length;
    if (!cleaned || overlaps(results, startCol, endCol)) continue;
    const parsed = parseLineSuffix(cleaned);
    // 排除纯数字/版本号（如 1/2）或既无行号又无常见扩展名的普通斜杠词
    if (!parsed.line && !CODE_EXT_RE.test(parsed.path)) continue;
    if (/^\d+\/\d+$/.test(parsed.path)) continue;
    results.push({
      kind: 'file',
      startCol,
      endCol,
      text: cleaned,
      ...parsed,
    });
  }

  for (const m of lineText.matchAll(BARE_FILE_LINE_RE)) {
    const startCol = m.index ?? -1;
    if (startCol < 0) continue;
    const cleaned = trimTrailingPunctuation(m[0]);
    const endCol = startCol + cleaned.length;
    if (!cleaned || overlaps(results, startCol, endCol)) continue;
    const parsed = parseLineSuffix(cleaned);
    if (!parsed.line) continue;
    results.push({
      kind: 'file',
      startCol,
      endCol,
      text: cleaned,
      ...parsed,
    });
  }

  results.sort((a, b) => a.startCol - b.startCol);
  return results;
}

/** 将相对路径基于当前工作区目录拼接为绝对路径；绝对路径直接返回。 */
export function resolveWorkspaceFilePath(rawPath: string, workspaceDir?: string | null): string {
  const trimmed = rawPath.trim();
  if (!trimmed) return '';
  if (/^[A-Za-z]:[\\/]/.test(trimmed) || trimmed.startsWith('/')) {
    return trimmed;
  }
  const base = (workspaceDir ?? '').trim().replace(/[\\/]+$/, '');
  if (!base) return trimmed;
  const rel = trimmed.replace(/^\.[\\/]+/, '');
  const sep = base.includes('\\') ? '\\' : '/';
  return `${base}${sep}${rel.replace(/[\\/]/g, sep)}`;
}

/** 将终端选区或输出片段包装为可直接发给对话的代码块引用。 */
export function formatSelectionForChat(rawText: string): string {
  const cleaned = rawText.replace(/\r\n/g, '\n').replace(/\s+$/, '');
  if (!cleaned.trim()) return '';
  const body = cleaned.trimEnd();
  return `终端输出：\n\`\`\`text\n${body}\n\`\`\``;
}
