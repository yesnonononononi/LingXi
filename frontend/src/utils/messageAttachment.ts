import type {ChatMessage, MessageAttachment} from '../types/chat';
import type {SessionAttachmentRef} from '../services/draft';
import {t} from '../i18n';

const IMAGE_EXTENSIONS = new Set(['png', 'jpg', 'jpeg', 'webp', 'gif']);

/** 判断附件是否为图片（按 kind → mime → 扩展名/文件名顺序识别）。 */
export function isImageAttachment(
  attachment: Pick<MessageAttachment, 'kind' | 'mime' | 'extension'> & { name?: string }
): boolean {
  if (attachment.kind === 'image') return true;
  if (attachment.kind === 'document' || attachment.kind === 'text') return false;
  if (attachment.mime?.toLowerCase().startsWith('image/')) return true;
  const rawExt = (attachment.extension ?? '').trim().replace(/^\./, '').toLowerCase();
  if (rawExt) return IMAGE_EXTENSIONS.has(rawExt);
  const name = attachment.name ?? '';
  const dot = name.lastIndexOf('.');
  if (dot >= 0 && dot < name.length - 1) {
    return IMAGE_EXTENSIONS.has(name.slice(dot + 1).trim().toLowerCase());
  }
  return false;
}

/** 将统一附件列表拆分为图片附件与纯文件附件两组，保持各自原始顺序。 */
export function splitMessageAttachments(
  attachments?: readonly MessageAttachment[] | null
): { images: MessageAttachment[]; files: MessageAttachment[] } {
  const images: MessageAttachment[] = [];
  const files: MessageAttachment[] = [];
  for (const attachment of attachments ?? []) {
    if (isImageAttachment(attachment)) {
      images.push(attachment);
    } else {
      files.push(attachment);
    }
  }
  return {images, files};
}

/** 统计一条消息中展示给用户的图片数量（统一附件图片 + 传统 imageUrls/imageUrl，去重后计数）。 */
export function countMessageImages(
  message?: Pick<ChatMessage, 'attachments' | 'imageUrls' | 'imageUrl'> | null
): number {
  if (!message) return 0;
  const fromAttachments = (message.attachments ?? []).filter(isImageAttachment).length;
  const fromUrls = message.imageUrls?.length ?? (message.imageUrl ? 1 : 0);
  return fromAttachments + fromUrls;
}

/** 统计一条消息中的文件附件数量（不含图片附件）。 */
export function countMessageFiles(
  message?: Pick<ChatMessage, 'attachments'> | null
): number {
  if (!message?.attachments?.length) return 0;
  return message.attachments.filter(item => !isImageAttachment(item)).length;
}

/** 格式化文件大小（B / KB / MB）。 */
export function formatAttachmentSize(sizeBytes: number): string {
  if (!Number.isFinite(sizeBytes) || sizeBytes <= 0) return '';
  if (sizeBytes < 1024) return `${Math.round(sizeBytes)} B`;
  if (sizeBytes < 1024 * 1024) return `${(sizeBytes / 1024).toFixed(1)} KB`;
  return `${(sizeBytes / (1024 * 1024)).toFixed(2)} MB`;
}

/** 从文件名或扩展名提取展示用的大写扩展名标签（如 `PDF` / `DOCX` / `MD`）。 */
export function resolveAttachmentExtLabel(attachment: Pick<MessageAttachment, 'name' | 'extension'>): string {
  const rawExt = (attachment.extension ?? '').trim().replace(/^\./, '');
  if (rawExt) return rawExt.toUpperCase();
  const dot = (attachment.name ?? '').lastIndexOf('.');
  if (dot >= 0 && dot < attachment.name.length - 1) {
    return attachment.name.slice(dot + 1).trim().toUpperCase();
  }
  return 'FILE';
}

/** 格式化纯文件卡片的元信息副标题（如 `PDF · 1 页 · 1.6 KB` 或 `DOCX · 42.3 KB`）。 */
export function formatAttachmentMeta(attachment: Pick<MessageAttachment, 'name' | 'extension' | 'sizeBytes' | 'pageCount'>): string {
  const parts: string[] = [resolveAttachmentExtLabel(attachment)];
  if (typeof attachment.pageCount === 'number' && attachment.pageCount > 0) {
    parts.push(t('chat.message.attachmentPages', {count: attachment.pageCount}));
  }
  const size = formatAttachmentSize(attachment.sizeBytes);
  if (size) {
    parts.push(size);
  }
  return parts.join(' · ');
}

/** 从上传回执转换为乐观渲染用的文件附件元数据（不伪造页数，待后端权威快照补齐）。 */
export function toOptimisticMessageAttachment(ref: SessionAttachmentRef): MessageAttachment {
  const dot = ref.name.lastIndexOf('.');
  const extension = dot >= 0 && dot < ref.name.length - 1
    ? ref.name.slice(dot + 1).toLowerCase()
    : '';
  return {
    id: ref.id,
    name: ref.name,
    extension,
    kind: ref.kind,
    mime: ref.mime,
    sizeBytes: ref.size,
    pageCount: null,
  };
}

/** 从已上传的 `MessageAttachment` 构造可用于「撤销回填」的 `SessionAttachmentRef`。 */
export function toSessionAttachmentRef(attachment: MessageAttachment): SessionAttachmentRef {
  const ext = (attachment.extension ?? '').toLowerCase();
  const isDoc = attachment.kind === 'document' || ext === 'pdf' || ext === 'docx' || ext === 'pptx' || ext === 'xlsx';
  return {
    id: attachment.id,
    name: attachment.name,
    size: attachment.sizeBytes,
    mime: attachment.mime ?? '',
    kind: isDoc ? 'document' : 'text',
  };
}
