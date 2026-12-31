/**
 * 本地文件链接：把 Markdown 里形如 `[预览代码](/D:/repo/a.cjs:34)` 的链接识别成本机文件。
 *
 * <p>解析只在这里做一次，判定结果由 markdown.ts（渲染）与 MarkdownRenderer（点击）共用，
 * 两边各写一份正则迟早会对不上。只认绝对路径：Web 链接（含 `//host/x` 这种协议相对地址）
 * 一律不接管，保持普通链接行为。</p>
 */

/** 本地文件链接的类名与 data 属性：渲染方与点击处理方共用，禁止各自再写一份字面量。 */
export const LOCAL_FILE_LINK_CLASS = 'lx-local-file';
export const LOCAL_FILE_PATH_ATTR = 'data-local-file-path';
export const LOCAL_FILE_LINE_ATTR = 'data-local-file-line';
export const LOCAL_FILE_LINE_END_ATTR = 'data-local-file-line-end';
export const LOCAL_FILE_DIR_ATTR = 'data-local-file-dir';
/** 行号徽标文案：有值才渲染（链接文本里已经写了行号时留空，避免同一件事显示两遍）。 */
export const LOCAL_FILE_LINE_BADGE_ATTR = 'data-local-file-line-badge';

/**
 * 本地图片框的类名。
 *
 * <p>框上挂 {@link LOCAL_FILE_PATH_ATTR}，所以点击（`MarkdownRenderer`）与右键菜单
 * （`useContextMenu`）用的仍是同一份「这是本机文件」的判据，不需要为图片再造一套属性。</p>
 */
export const LOCAL_IMAGE_FRAME_CLASS = 'lx-local-image-frame';

const WINDOWS_ABSOLUTE = /^[a-zA-Z]:[\\/]/;
const TRAILING_LINE_OR_RANGE = /(?::(\d+)(?:-(\d+))?|#L(\d+)(?:-L?(\d+))?)$/;

export interface LocalFileLinkTarget {
  /** 文件或目录绝对路径；`/D:/x` 这种多写前导斜杠的写法已归一成 `D:/x`。 */
  path: string;
  /** 起始行号（1 起）；链接没带行号时为空。 */
  line?: number;
  /** 结束行号（1 起，且大于起始行号）；仅区间写法存在。 */
  endLine?: number;
  /** 是否为目录链接（以 `/` 或 `\` 结尾）。 */
  isDir?: boolean;
}

/**
 * 从链接地址里取出本地文件路径、可选行号（含区间）与目录标记。
 *
 * @param href Markdown 渲染后的 href（markdown-it 已做百分号编码，这里要还原）。
 * @returns 本机绝对路径则返回目标，Web 链接、相对路径、空值返回 undefined。
 */
export function parseLocalFileLink(href: string | null | undefined): LocalFileLinkTarget | undefined {
  const raw = typeof href === 'string' ? href.trim() : '';
  // 协议相对地址（//example.com/x）同样以 / 开头，必须先按 Web 链接排除。
  if (!raw || raw.startsWith('//')) return undefined;
  const decoded = decodeHref(raw);
  if (decoded.startsWith('//')) return undefined;

  const matched = TRAILING_LINE_OR_RANGE.exec(decoded);
  const pathRaw = matched ? decoded.slice(0, matched.index) : decoded;
  const path = normalizeAbsolutePath(pathRaw);
  if (!path) return undefined;

  if (matched) {
    const start = Number(matched[1] ?? matched[3] ?? 0);
    const endRaw = matched[2] ?? matched[4];
    const end = endRaw ? Number(endRaw) : 0;
    if (start >= 1 && end > start) return { path, line: start, endLine: end };
    if (start >= 1) return { path, line: start };
    return { path };
  }

  const isDir = (path.endsWith('/') || path.endsWith('\\')) && path.length > 1 && !/^[a-zA-Z]:[\\/]$/.test(path);
  return isDir ? { path, isDir: true } : { path };
}

/**
 * 展示用的完整位置（路径 + 行号/区间）：tooltip 与日志直接读它，避免各自拼字符串。
 *
 * @param target 解析结果。
 * @returns 例如 `D:/repo/a.cjs:34` 或 `D:/repo/a.cjs:12-28`。
 */
export function formatLocalFileLocation(target: LocalFileLinkTarget): string {
  if (target.line && target.endLine) return `${target.path}:${target.line}-${target.endLine}`;
  return target.line ? `${target.path}:${target.line}` : target.path;
}

/**
 * 从本机绝对路径中提取文件名（或目录名），兼容 `/` 与 `\` 分隔符及末尾斜杠。
 */
export function extractLocalFileName(path: string): string {
  const trimmed = typeof path === 'string' ? path.trim() : '';
  if (!trimmed) return '';
  const withoutTrailing = trimmed.replace(/[\\/]+$/, '');
  if (!withoutTrailing) return trimmed;
  const parts = withoutTrailing.split(/[\\/]/).filter(Boolean);
  return parts.length ? parts[parts.length - 1] : withoutTrailing;
}

/**
 * 判断一段可见文本里是否已经写了这个行号。
 *
 * <p>链接文本常常自带「(line 34)」「第 34 行」，界面再补一个徽标就是同一件事说两遍。
 * 用 `\D` 而不是 `\b` 围栏，`342` 才不会被 `34` 误判成命中。</p>
 *
 * @param text 链接可见文本。
 * @param line 行号。
 * @returns 文本里已有该行号时为 true。
 */
export function mentionsLine(text: string, line: number): boolean {
  return new RegExp(`(^|\\D)${line}(\\D|$)`).test(text);
}

/** URL 协议前缀（http:、mailto:、data: 等）；Windows 盘符路径由 {@link parseLocalFileLink} 先行接管。 */
const URL_SCHEME = /^[a-zA-Z][a-zA-Z0-9+.-]*:/;

/**
 * 把文档里的相对地址按当前文档所在目录解析成本机绝对路径。
 *
 * <p>只在文档有本机位置时才有意义（文件预览）：聊天正文传不进基路径，就仍按普通链接处理。
 * 带协议、协议相对、页内锚点与绝对路径一律返回 undefined —— 绝对路径的唯一判据仍是
 * {@link parseLocalFileLink}，不在这里再判一次。</p>
 *
 * @param basePath 当前文档的本机绝对路径（反斜杠写法会归一成 `/`）。
 * @param href 文档里的 href / src 原值（可能带 query、hash 或百分号编码）。
 * @returns 解析后的绝对路径（目录相对路径保留末尾 `/`）；无法解析时为 undefined。
 */
export function resolveRelativePath(basePath: string | null | undefined, href: string | null | undefined): string | undefined {
  const base = typeof basePath === 'string' ? basePath.replace(/\\/g, '/') : '';
  const raw = typeof href === 'string' ? href.trim() : '';
  if (!base || !raw || raw.startsWith('//') || raw.startsWith('#') || URL_SCHEME.test(raw)) return undefined;
  if (parseLocalFileLink(raw)) return undefined;
  const decoded = decodeHref(raw).replace(/[?#].*$/, '').replace(/\\/g, '/');
  // 以 `/` 开头是站点根路径，和本机目录无关，不猜。
  if (!decoded || decoded.startsWith('/')) return undefined;
  const baseDir = base.slice(0, base.lastIndexOf('/') + 1);
  if (!baseDir) return undefined;
  const resolved = normalizeSegments(baseDir + decoded);
  if (!resolved) return undefined;
  return decoded.endsWith('/') && !resolved.endsWith('/') ? `${resolved}/` : resolved;
}

/** 归一 `.` 与 `..` 段落；根与盘符段不可回退。 */
function normalizeSegments(path: string): string {
  const prefix = path.startsWith('/') ? '/' : '';
  const segments: string[] = [];
  for (const part of path.split('/')) {
    if (!part || part === '.') continue;
    if (part === '..') {
      const last = segments[segments.length - 1];
      if (last && !/^[a-zA-Z]:$/.test(last)) segments.pop();
      continue;
    }
    segments.push(part);
  }
  return prefix + segments.join('/');
}

/** 还原 markdown-it 的百分号编码；带裸 `%` 的路径解码会抛错，此时原样使用比丢掉链接更合适。 */
function decodeHref(raw: string): string {
  try {
    return decodeURIComponent(raw);
  } catch {
    return raw;
  }
}

/** 归一成本机绝对路径；不是绝对路径返回 undefined。 */
function normalizeAbsolutePath(value: string): string | undefined {
  if (!value) return undefined;
  // `/D:/repo/a.cjs` 的前导斜杠只是 Markdown 写法，Windows 盘符路径要还原成 `D:/repo/a.cjs`。
  const path = value.startsWith('/') && WINDOWS_ABSOLUTE.test(value.slice(1)) ? value.slice(1) : value;
  if (WINDOWS_ABSOLUTE.test(path)) return path;
  // 其余只认 POSIX 绝对路径；协议相对的 `//host/x` 上面已经挡掉。
  return path.startsWith('/') ? path : undefined;
}
