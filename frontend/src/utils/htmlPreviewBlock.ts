import {extractLocalFileName, parseLocalFileLink} from './localFileLink';

/** 聊天正文 HTML 沙箱预览围栏语言标识。 */
export const HTML_PREVIEW_FENCE_LANG = 'lx-preview';

/** 净化后占位节点的索引属性名；由 markdown.ts 写入，MarkdownContent.ts 挂载组件时读取。 */
export const HTML_PREVIEW_INDEX_ATTR = 'data-html-preview-index';

export const DEFAULT_HTML_PREVIEW_HEIGHT = 420;
export const MIN_HTML_PREVIEW_HEIGHT = 180;
export const MAX_HTML_PREVIEW_HEIGHT = 960;

const HTML_PREVIEW_EXT_RE = /\.html?$/i;

export type HtmlPreviewErrorCode = 'missing_path' | 'invalid_path' | 'unsupported_ext';

export interface HtmlPreviewSpec {
  /** 原始围栏正文；流式未闭合或解析失败时用于回退展示。 */
  source: string;
  /** 围栏是否已闭合（或非流式状态）；未闭合时不触发读盘与 iframe 挂载。 */
  complete: boolean;
  /** 归一后的本机绝对路径（仅 .html/.htm）；无效时为空串。 */
  path: string;
  /** 预览卡片标题；缺省取文件名。 */
  title: string;
  /** 预览区高度（px），已钳位到合理范围。 */
  height: number;
  /** 校验失败原因；仅在字段缺失、非绝对路径或非 HTML 文件时存在。 */
  errorCode?: HtmlPreviewErrorCode;
}

/** 去掉 YAML 风格的外层单双引号，兼容模型顺手给路径或标题加引号的写法。 */
function stripWrappingQuotes(value: string): string {
  const trimmed = value.trim();
  if (trimmed.length >= 2) {
    const first = trimmed[0];
    const last = trimmed[trimmed.length - 1];
    if ((first === '"' && last === '"') || (first === '\'' && last === '\'')) {
      return trimmed.slice(1, -1).trim();
    }
  }
  return trimmed;
}

function parseHeight(raw: string | undefined): number {
  if (!raw) return DEFAULT_HTML_PREVIEW_HEIGHT;
  const matched = /^(\d{2,4})(?:px)?$/i.exec(raw.trim());
  if (!matched) return DEFAULT_HTML_PREVIEW_HEIGHT;
  const parsed = Number(matched[1]);
  if (!Number.isFinite(parsed)) return DEFAULT_HTML_PREVIEW_HEIGHT;
  return Math.min(MAX_HTML_PREVIEW_HEIGHT, Math.max(MIN_HTML_PREVIEW_HEIGHT, parsed));
}

/**
 * 解析 ` ```lx-preview ` 围栏正文。
 *
 * <p>采用极简 `key: value` 行语法（path / title / height），不引入 YAML 解析器依赖；
 * 路径判定复用 {@link parseLocalFileLink}，确保与本地文件链接、本地图片口径一致。</p>
 */
export function parseHtmlPreviewBlock(source: string, complete: boolean): HtmlPreviewSpec {
  let rawPath = '';
  let rawTitle = '';
  let rawHeight: string | undefined;

  for (const line of source.replace(/\r\n?/g, '\n').split('\n')) {
    const trimmed = line.trim();
    if (!trimmed || trimmed.startsWith('#')) continue;
    const colonIndex = trimmed.indexOf(':');
    if (colonIndex <= 0) continue;
    const key = trimmed.slice(0, colonIndex).trim().toLowerCase();
    const value = stripWrappingQuotes(trimmed.slice(colonIndex + 1));
    if (key === 'path') {
      rawPath = value;
    } else if (key === 'title') {
      rawTitle = value;
    } else if (key === 'height') {
      rawHeight = value;
    }
  }

  const height = parseHeight(rawHeight);
  if (!rawPath) {
    return {
      source,
      complete,
      path: '',
      title: rawTitle,
      height,
      errorCode: 'missing_path',
    };
  }

  const target = parseLocalFileLink(rawPath);
  if (!target || target.isDir) {
    return {
      source,
      complete,
      path: '',
      title: rawTitle,
      height,
      errorCode: 'invalid_path',
    };
  }

  if (!HTML_PREVIEW_EXT_RE.test(target.path)) {
    return {
      source,
      complete,
      path: target.path,
      title: rawTitle || extractLocalFileName(target.path),
      height,
      errorCode: 'unsupported_ext',
    };
  }

  return {
    source,
    complete,
    path: target.path,
    title: rawTitle || extractLocalFileName(target.path),
    height,
  };
}
