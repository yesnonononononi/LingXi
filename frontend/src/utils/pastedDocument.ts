export interface PastedDocument {
  id: string;
  title: string;
  content: string;
  charCount: number;
  lineCount: number;
  language?: string;
}

export const LARGE_TEXT_MIN_CHARS = 500;
export const LARGE_TEXT_MIN_LINES = 15;
export const LARGE_TEXT_MIN_TOTAL_FOR_LINES = 200;

/**
 * 判断粘贴的文本是否达到「大长度文本」阈值，应当转换为文档小卡片。
 *
 * <p>阈值规则：
 * 1. 字符数 >= 500；或者
 * 2. 行数 >= 15 行且总字符数 >= 200（例如代码片段、调用栈日志、列表）。</p>
 */
export function isLargePastedText(text: string): boolean {
  if (!text) return false;
  if (text.length >= LARGE_TEXT_MIN_CHARS) return true;
  const lines = text.split(/\r\n|\r|\n/);
  return lines.length >= LARGE_TEXT_MIN_LINES && text.trim().length >= LARGE_TEXT_MIN_TOTAL_FOR_LINES;
}

/**
 * 从文本内容提取贴切的标题（如首行注释文件名、Markdown 标题或前几十个字）。
 */
export function resolvePastedDocumentTitle(text: string, fallbackTitle = '已粘贴文本'): string {
  if (!text) return fallbackTitle;
  const lines = text.split(/\r\n|\r|\n/).map(line => line.trim()).filter(Boolean);
  if (lines.length === 0) return fallbackTitle;

  const firstLine = lines[0] ?? '';
  // 识别常见文件头注释，例如 // filename.ts 或 # filename.py 或 /* filename.css */
  const commentMatch = firstLine.match(/^(?:\/\/\s*|#\s*|\/\*\s*|<!--\s*)([A-Za-z0-9_./\\-]+\.[A-Za-z0-9]+)(?:\s*\*\/|\s*-->)?$/);
  if (commentMatch?.[1]) {
    return commentMatch[1];
  }

  // 识别 Markdown 标题，如 # 架构说明
  const headingMatch = firstLine.match(/^#{1,6}\s+(.+)$/);
  if (headingMatch?.[1]) {
    return headingMatch[1].slice(0, 30).trim();
  }

  // 避免将单独的括号/标点作为标题，向下搜寻一个有具体文本的行
  for (const line of lines.slice(0, 3)) {
    const cleaned = line.replace(/^[/*#\s]+/, '').trim();
    if (cleaned.length >= 3 && !/^[{}[\]();,]+$/.test(cleaned)) {
      return cleaned.slice(0, 26).trim();
    }
  }

  return fallbackTitle;
}

/**
 * 格式化文档统计信息（如 "1.2k 字符 · 32 行" 或 "450 字符 · 16 行"）。
 */
export function formatDocumentStat(doc: { charCount: number; lineCount: number }): string {
  const chars = doc.charCount >= 1000 ? `${(doc.charCount / 1000).toFixed(1)}k` : `${doc.charCount}`;
  return `${chars} 字符 · ${doc.lineCount} 行`;
}

let docCounter = 0;

/**
 * 根据粘贴的大文本创建 PastedDocument 实体。
 */
export function createPastedDocument(
  text: string,
  options?: { title?: string; fallbackTitle?: string; id?: string }
): PastedDocument {
  const lines = text.split(/\r\n|\r|\n/);
  const id = options?.id || `doc_${Date.now()}_${++docCounter}`;
  const title = options?.title || resolvePastedDocumentTitle(text, options?.fallbackTitle);
  return {
    id,
    title,
    content: text,
    charCount: text.length,
    lineCount: lines.length,
  };
}

/** 为文档内容选择不会与正文反引号冲突的最短代码围栏（至少 3 个反引号）。 */
function fenceFor(content: string): string {
  let maxRun = 0;
  let currentRun = 0;
  for (let i = 0; i < content.length; i++) {
    if (content[i] === '`') {
      currentRun++;
      if (currentRun > maxRun) maxRun = currentRun;
    } else {
      currentRun = 0;
    }
  }
  return '`'.repeat(Math.max(3, maxRun + 1));
}

/**
 * 将用户在输入框键入的提示词与文档卡片正文拼装为本轮发送给模型的完整 prompt。
 *
 * <p>排版规则：
 * 1. 存在用户 prompt 时置于顶部，下方以空行分隔各文档块。
 * 2. 文档使用带标题与代码栅格（若文档含连续反引号则自动升档为更长围栏避免解析截断）。
 * 3. 仅有文档而无提示词时直接返回文档代码块。</p>
 */
export function composeMessageWithDocuments(inputText: string, documents: PastedDocument[]): string {
  const trimmed = inputText.trim();
  if (documents.length === 0) return trimmed;

  const docBlocks = documents.map(doc => {
    const fence = fenceFor(doc.content);
    const header = doc.title ? `[文档: ${doc.title}]\n` : '';
    return `${header}${fence}\n${doc.content}\n${fence}`;
  }).join('\n\n');

  if (!trimmed) {
    return docBlocks;
  }
  return `${trimmed}\n\n${docBlocks}`;
}

export interface ParsedMessageDocuments {
  text: string;
  documents: PastedDocument[];
}

const DOCUMENT_BLOCK_PATTERN = /(?:^|\r?\n)\[文档: ([^\r\n]+)\]\r?\n(`{3,})\r?\n([\s\S]*?)\r?\n\2(?=\r?\n\r?\n|\r?\n?$)/g;

/**
 * 将用户消息正文按与输入框相同的口径解析为「附带文本 + 逻辑文档卡片」集合。
 *
 * <p><b>只认显式标记，不按长度猜</b>：文档卡片是**输入时刻**的一个决定 —— 输入区判定
 * `isLargePastedText` 后把它包成 `[文档: 标题]` 代码栅格，标记就是那次决定的留痕。
 * 渲染时再按长度反推，会把根本没经过输入区的正文也折成卡片：机器生成的提示词
 * （行评论送审、定时任务派发）一律 500 字符以上，用户明明要读的内容被折成一块占位卡片；
 * 用户在输入区点「转为纯文本」把文档摊平后，发出去又被折回去。</p>
 *
 * <p>长度阈值仍然只在输入区使用（`ChatInputArea#handlePaste` → 是否转成卡片），
 * 因此「要不要折」只有一个决策点，渲染层只负责读标记。</p>
 */
export function parseMessageDocuments(content: string): ParsedMessageDocuments {
  if (!content) {
    return { text: '', documents: [] };
  }

  const documents: PastedDocument[] = [];
  const textParts: string[] = [];
  let cursor = 0;

  DOCUMENT_BLOCK_PATTERN.lastIndex = 0;
  let match: RegExpExecArray | null = DOCUMENT_BLOCK_PATTERN.exec(content);
  while (match !== null) {
    const leadingText = content.slice(cursor, match.index).trim();
    if (leadingText) {
      textParts.push(leadingText);
    }
    const title = match[1] ?? '';
    const docContent = match[3] ?? '';
    documents.push(
      createPastedDocument(docContent, {
        title,
        id: `msg_doc_${documents.length}`
      })
    );
    cursor = match.index + match[0].length;
    match = DOCUMENT_BLOCK_PATTERN.exec(content);
  }

  if (documents.length === 0) {
    return { text: content, documents: [] };
  }

  const trailingText = content.slice(cursor).trim();
  if (trailingText) {
    textParts.push(trailingText);
  }

  return {
    text: textParts.join('\n\n'),
    documents
  };
}
