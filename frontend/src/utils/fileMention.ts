import type {SessionAttachmentRef} from '../services/draft';

export const MENTION_IMAGE_MAX_BYTES = 10 * 1024 * 1024;

export const MENTION_IMAGE_EXTENSIONS = new Set([
  '.png',
  '.jpg',
  '.jpeg',
  '.webp',
  '.gif',
]);

export const MENTION_DOCUMENT_EXTENSIONS = new Set([
  '.docx',
  '.pptx',
  '.xlsx',
  '.pdf',
]);

export type MentionFileKind = 'image' | 'document' | 'text';

export interface MentionedWorkspaceFile {
  path: string;
  name: string;
  kind: MentionFileKind;
  /** 本地选择器/拖拽直接拿到的 File；工作区 @ 引用则为空，发送时经主进程读字节再上传。 */
  file?: File;
  /** 从待发送队列撤销回填时自带的已上传会话附件引用（发送时直接复用，不重复上传）。 */
  uploadedRef?: SessionAttachmentRef;
}

export interface FileMentionInputProbe {
  inputType?: string;
  data?: string | null;
  isComposing?: boolean;
}

function extensionOf(filePath: string): string {
  const dot = filePath.lastIndexOf('.');
  return dot < 0 ? '' : filePath.slice(dot).toLowerCase();
}

/** 判断相对路径/文件名是否为支持直接随消息上传的图片格式。 */
export function isSupportedMentionImage(filePath: string): boolean {
  return MENTION_IMAGE_EXTENSIONS.has(extensionOf(filePath));
}

/** 判断相对路径/文件名是否为支持后端提取的 Office 文档格式。 */
export function isSupportedMentionDocument(filePath: string): boolean {
  return MENTION_DOCUMENT_EXTENSIONS.has(extensionOf(filePath));
}

/**
 * 判定本次输入是否应当在光标处唤出 `@` 文件搜索菜单。
 *
 * <p>仅响应键盘真实键入 `@`（跳过 IME 组合输入与粘贴/拖放），
 * 并在前面紧邻 ASCII 字母数字/点/下划线/连字符时忽略，避免输入邮箱地址时误弹窗。</p>
 */
export function isFileMentionTrigger(
  probe: FileMentionInputProbe,
  text: string,
  anchor: number
): boolean {
  if (probe.isComposing) return false;
  const type = probe.inputType ?? '';
  if (type === 'insertFromPaste' || type === 'insertFromDrop') return false;
  if (probe.data !== '@') return false;
  if (anchor < 0 || text[anchor] !== '@') return false;
  if (anchor === 0) return true;
  return !/[A-Za-z0-9._-]/.test(text[anchor - 1] ?? '');
}

/**
 * 根据 `@` 锚点与当前光标解析实时搜索词；光标移回锚点前或中间出现空白时返回 null（收起菜单）。
 */
export function resolveFileMentionQuery(text: string, anchor: number, caret: number): string | null {
  if (anchor < 0 || text[anchor] !== '@' || caret < anchor + 1) return null;
  const raw = text.slice(anchor + 1, caret);
  if (/\s/.test(raw)) return null;
  return raw;
}

/**
 * 选中文件后移除输入框中的 `@关键词` 触发文本，避免与行内标签重复展示；
 * 若前后均为空白则合并为一个空格，保持光标位置自然。
 */
export function stripFileMentionTrigger(
  text: string,
  anchor: number,
  caret: number
): { text: string; caret: number } {
  const safeAnchor = Math.min(Math.max(anchor, 0), text.length);
  const safeCaret = Math.min(Math.max(caret, safeAnchor + 1), text.length);
  const before = text.slice(0, safeAnchor);
  let after = text.slice(safeCaret);
  if (/[ \t]$/.test(before) && /^[ \t]/.test(after)) {
    after = after.slice(1);
  }
  return {
    text: before + after,
    caret: before.length,
  };
}

/** 本机绝对路径判据：Windows 盘符或 POSIX 开头斜杠。 */
export function isAbsoluteLocalPath(path: string): boolean {
  return /^[A-Za-z]:[\\/]/.test(path) || path.startsWith('/');
}

/**
 * 文件三分类判据（扩展名唯一决定）：
 * - 图片 → `'image'`（走草稿图片通道）
 * - OOXML / PDF 文档（docx/pptx/xlsx/pdf）→ `'document'`（走附件上传，服务端提取或索引）
 * - 其余 → `'text'`（走附件上传，服务端按 UTF-8 校验或明确拒收）
 */
export function classifyLocalFile(name: string): MentionFileKind {
  if (isSupportedMentionImage(name)) return 'image';
  if (isSupportedMentionDocument(name)) return 'document';
  return 'text';
}
