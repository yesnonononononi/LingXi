export const MENTION_INLINE_MAX_BYTES = 100 * 1024;
export const MENTION_IMAGE_MAX_BYTES = 10 * 1024 * 1024;

export const MENTION_IMAGE_EXTENSIONS = new Set([
  '.png',
  '.jpg',
  '.jpeg',
  '.webp',
  '.gif',
]);

export type MentionFileKind = 'file' | 'image';

export interface MentionedWorkspaceFile {
  path: string;
  name: string;
  kind: MentionFileKind;
}

export interface MentionPathReference {
  /** 提示词里展示用的路径：工作区引用给相对路径，上传进来的本地文件给文件名。 */
  displayPath: string;
  absolutePath: string;
  size: number;
}

export interface FileMentionInputProbe {
  inputType?: string;
  data?: string | null;
  isComposing?: boolean;
}

/** 判断相对路径/文件名是否为支持直接随消息上传的图片格式。 */
export function isSupportedMentionImage(filePath: string): boolean {
  const dot = filePath.lastIndexOf('.');
  if (dot < 0) return false;
  return MENTION_IMAGE_EXTENSIONS.has(filePath.slice(dot).toLowerCase());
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

/** 为超过 100 KB 的文件生成绝对路径引用块。 */
export function composeMentionPathBlocks(refs: MentionPathReference[]): string {
  return refs
    .map(ref => `[文件引用: ${ref.displayPath}]\n绝对路径: ${ref.absolutePath}（超过 100 KB，请按绝对路径按需读取）`)
    .join('\n\n');
}

/** 本机绝对路径判据：Windows 盘符或 POSIX 开头斜杠（上传进来的路径只可能是这两种）。 */
export function isAbsoluteLocalPath(path: string): boolean {
  return /^[A-Za-z]:[\\/]/.test(path) || path.startsWith('/');
}

/**
 * 从系统文件选择器拿到的文件属于哪一类：图片走草稿上传，其余一律按文本引用。
 *
 * <p>只有一个判据（扩展名）。二进制文件由主进程 `readMentionFile` 在发送时拒绝，
 * 前端不维护 MIME 白名单 —— 两套判据必然会分叉。</p>
 */
export function classifyLocalFile(name: string): MentionFileKind {
  return isSupportedMentionImage(name) ? 'image' : 'file';
}
