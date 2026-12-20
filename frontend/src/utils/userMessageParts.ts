import {createPastedDocument, isLargePastedText, parseMessageDocuments, type PastedDocument} from './pastedDocument';

/**
 * 用户消息气泡里的一条代码行评论（对应 `LineReviewPrompt.render` 生成的一个块）。
 *
 * <p>参数形状与后端 `ValidatedLineReview.ResolvedComment` 对齐：区间两端都含、1 起，
 * `code` 逐行对齐 `start + offset`。</p>
 */
export interface UserLineReviewItem {
  id: string;
  /** 文件名（不含行号），例如 `docker-compose.yml`。 */
  fileName: string;
  /** 绝对路径，点击打开文件预览时用。 */
  filePath: string;
  /** 区间起始行。 */
  start: number;
  /** 区间结束行；单行评论时等于 `start`。 */
  end: number;
  /** 逐行代码原文，下标 0 对应 `start`。 */
  code: string[];
  /** 用户写的评论正文（可能多行）。 */
  comment: string;
}

/**
 * 用户消息正文的一个片段。按原文顺序排列，由各自渲染器展示。
 *
 * - `text`：普通文本，原样展示；
 * - `lineReview`：代码行评论块，折成 `[文件名:起-止]` 占位标签；
 * - `document`：输入区粘贴时写入的 `[文档: 标题]` 标记；
 * - `longText`：没有显式标记但长度过阈值的纯文本，按文档卡片收敛。
 */
export type UserMessagePart =
  | {kind: 'text'; id: string; text: string}
  | {kind: 'lineReview'; id: string; items: UserLineReviewItem[]}
  | {kind: 'document'; id: string; document: PastedDocument}
  | {kind: 'longText'; id: string; document: PastedDocument};

/**
 * 后端 `LineReviewPrompt` 的块首行：`- [file:7-9](/abs:7) 当前内容：`。
 *
 * <p>只锤「列表符号 + `[文本](路径:行号)`」：尾注措辞、行首缩进怎么写都能认出来，
 * 后端改措辞不会让气泡折叠失效。</p>
 */
const BLOCK_HEADER = /^[-*]\s*\[([^\]]+)\]\(([^()\s]+):(\d+)\)/;
/** 块内代码行：`行号 | 内容`，缩进与竖线形态不敏感。 */
const CODE_LINE = /^\s*(\d+)\s*[|｜]\s?(.*)$/;
/** 块内评论行：`评论：`，缩进与冒号形态不敏感。 */
const COMMENT_LINE = /^\s*评论\s*[：:]\s?(.*)$/;
/** 块头标签尾部的行区间：`file:3-5` 带区间、`file:7` 只单行（对齐后端 `LineReviewPrompt.span`）。 */
const LABEL_RANGE = /:(\d+)(?:-(\d+))?\s*$/;

interface RawLineReviewBlock {
  fileName: string;
  filePath: string;
  start: number;
  end: number;
  code: string[];
  comment: string;
  /** 块结束后的下一行下标。 */
  next: number;
}

/**
 * 结束行：优先取块头标签里写明的区间，标签没写或写得倒挂时再按代码行数推。
 *
 * <p>评论可以只带正文不带原文（后端 `code` 允许空列表），拿代码行数推区间在那种块里会退成单行，
 * 而区间本来就写在标签里。</p>
 */
function rangeEnd(label: string, start: number, codeRowCount: number): number {
  const matched = LABEL_RANGE.exec(label);
  const declared = matched ? Number(matched[2] ?? matched[1]) : Number.NaN;
  if (Number.isFinite(declared) && declared >= start) return declared;
  return start + Math.max(codeRowCount, 1) - 1;
}

/**
 * 从 `index` 处读一个行评论块；不是块时返回 undefined（调用方当普通文本处理）。
 *
 * <p>只认后端生成格式的**完整块**（块头 + 代码行或评论至少一项）：正文里随手出现的
 * `- [x](y:1)` 不会因为长得像就被折叠掉。</p>
 */
function readLineReviewBlock(lines: string[], index: number): RawLineReviewBlock | undefined {
  const header = BLOCK_HEADER.exec(lines[index] ?? '');
  if (!header) return undefined;

  const filePath = header[2] ?? '';
  const start = Number(header[3]);
  if (!filePath || !Number.isFinite(start) || start < 1) return undefined;

  const code: string[] = [];
  let cursor = index + 1;
  while (cursor < lines.length) {
    const codeMatch = CODE_LINE.exec(lines[cursor] ?? '');
    if (!codeMatch) break;
    code.push(codeMatch[2] ?? '');
    cursor++;
  }

  let comment = '';
  const commentMatch = cursor < lines.length ? COMMENT_LINE.exec(lines[cursor] ?? '') : null;
  if (commentMatch) {
    const textLines = [commentMatch[1] ?? ''];
    cursor++;
    // 多行评论：后续既不是块头也不是代码行的非空行续接，直到块结束。
    while (cursor < lines.length) {
      const line = lines[cursor] ?? '';
      if (!line.trim() || BLOCK_HEADER.test(line) || CODE_LINE.test(line)) break;
      textLines.push(line.trim());
      cursor++;
    }
    comment = textLines.join('\n').trim();
  }

  const fileName = (header[1] ?? '').replace(/:\d+(?:-\d+)?$/, '') || filePath;
  if (!code.length && !comment) return undefined;
  return {
    fileName,
    filePath,
    start,
    end: rangeEnd(header[1] ?? '', start, code.length),
    code,
    comment,
    next: cursor
  };
}

interface RawSegment {
  kind: 'text' | 'lineReview';
  text?: string;
  items?: UserLineReviewItem[];
}

/**
 * 把正文按行切成「普通文本段 / 行评论段」。
 *
 * <p>行扫描而不是跨行正则：块之间的空行、代码行里的 `- [`、多行评论都要按行判断，
 * 一条贪婪正则会在第一处歧义上把整个块吃掉。</p>
 */
function splitLineReviewSegments(content: string): RawSegment[] {
  const lines = content.split(/\r\n|\r|\n/);
  const segments: RawSegment[] = [];
  let textBuffer: string[] = [];
  let pendingItems: UserLineReviewItem[] = [];

  const flushText = (): void => {
    const text = textBuffer.join('\n').trim();
    textBuffer = [];
    if (text) segments.push({kind: 'text', text});
  };
  const flushItems = (): void => {
    if (!pendingItems.length) return;
    segments.push({kind: 'lineReview', items: pendingItems});
    pendingItems = [];
  };

  let index = 0;
  while (index < lines.length) {
    const block = readLineReviewBlock(lines, index);
    if (!block) {
      // 评论段与文本段严格按原文顺序排列：先收掉已累积的评论，再攒文本。
      flushItems();
      textBuffer.push(lines[index] ?? '');
      index++;
      continue;
    }
    flushText();
    pendingItems.push({
      id: `line_review_${segments.length}_${pendingItems.length}`,
      fileName: block.fileName,
      filePath: block.filePath,
      start: block.start,
      end: block.end,
      code: block.code,
      comment: block.comment
    });
    index = block.next;
  }
  flushText();
  flushItems();
  return segments;
}

/**
 * 解析用户消息正文为有序片段集合。
 *
 * <p>收敛口径（用户确认）：代码行评论块折成占位标签；没有 `[文档:]` 标记但超过
 * `isLargePastedText` 阈值的纯文本按文档卡片展示，卡片可点开看全文。
 * 其余内容一律原样展示 —— 新增类型只在这里加分派分支。</p>
 */
export function parseUserMessageParts(content: string): UserMessagePart[] {
  if (!content) return [];
  const parts: UserMessagePart[] = [];
  for (const segment of splitLineReviewSegments(content)) {
    if (segment.kind === 'lineReview') {
      parts.push({kind: 'lineReview', id: `part_${parts.length}`, items: segment.items ?? []});
      continue;
    }
    const {text, documents} = parseMessageDocuments(segment.text ?? '');
    if (text) {
      parts.push(
        documents.length === 0 && isLargePastedText(text)
          ? {
              kind: 'longText',
              id: `part_${parts.length}`,
              document: createPastedDocument(text, {id: `msg_long_${parts.length}`})
            }
          : {kind: 'text', id: `part_${parts.length}`, text}
      );
    }
    for (const document of documents) {
      parts.push({kind: 'document', id: `part_${parts.length}`, document});
    }
  }
  return parts;
}
