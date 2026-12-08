import {toObject} from './json';
import {extractLastSegment} from './path';

export interface DocumentToolResultView {
  title: string;
  mode: 'text' | 'images';
  startPage: number | null;
  endPage: number | null;
  totalPages: number | null;
  body: string;
  truncated: boolean;
  sparse: boolean;
  nextStartPage: number | null;
}

const PDF_TEXT_HEADER = /^《(.+?)》第 (\d+)-(\d+) 页（共 (\d+) 页）(?:\r?\n\r?\n([\s\S]*))?$/;
const PDF_IMAGE_HEADER = /^已将《(.+?)》第 (\d+)-(\d+) 页（共 (\d+) 页）渲染为图片[^\r\n]*/;
const TRAILING_PROMPT_HINT = /\r?\n+\[提示:\s*([^\]]+)\]\s*$/;
const MORE_PAGES_HINT = /后续还有第\s*(\d+)-\d+\s*页/;

/**
 * 解析 {@code read_document} 的文本返回，提取文档标题、页码区间与阅读模式，
 * 并剥离末尾仅面向模型的 {@code [提示: ...]} 续读指令，转为结构化标志。
 */
export function parseDocumentToolResult(rawText: string, rawArgs?: unknown): DocumentToolResultView {
  let text = (rawText ?? '').trim();
  let truncated = false;
  let sparse = false;
  let nextStartPage: number | null = null;

  while (true) {
    const match = TRAILING_PROMPT_HINT.exec(text);
    if (!match) break;
    const hint = match[1] ?? '';
    if (/截断/.test(hint)) truncated = true;
    if (/有效文本极少|扫描件/.test(hint)) sparse = true;
    const moreMatch = MORE_PAGES_HINT.exec(hint);
    if (moreMatch?.[1]) {
      const parsedNext = Number(moreMatch[1]);
      if (Number.isFinite(parsedNext)) nextStartPage = parsedNext;
    }
    text = text.slice(0, match.index).trimEnd();
  }

  const imageMatch = PDF_IMAGE_HEADER.exec(text);
  if (imageMatch) {
    return {
      title: imageMatch[1] ?? '',
      mode: 'images',
      startPage: Number(imageMatch[2]),
      endPage: Number(imageMatch[3]),
      totalPages: Number(imageMatch[4]),
      body: '',
      truncated,
      sparse,
      nextStartPage,
    };
  }

  const textMatch = PDF_TEXT_HEADER.exec(text);
  if (textMatch) {
    return {
      title: textMatch[1] ?? '',
      mode: 'text',
      startPage: Number(textMatch[2]),
      endPage: Number(textMatch[3]),
      totalPages: Number(textMatch[4]),
      body: (textMatch[5] ?? '').trim(),
      truncated,
      sparse,
      nextStartPage,
    };
  }

  const args = toObject(rawArgs, {});
  const pathArg = typeof args.path === 'string' ? args.path.trim() : '';
  const title = pathArg ? extractLastSegment(pathArg) : '';
  return {
    title,
    mode: 'text',
    startPage: null,
    endPage: null,
    totalPages: null,
    body: text,
    truncated,
    sparse,
    nextStartPage,
  };
}
