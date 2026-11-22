import {computed, ref} from 'vue';
import {AgentAPI} from '../services/agent';
import {isOk} from '../utils/api';
import {t} from '../i18n';
import type {DraftImageRef} from '../services/draft';

/**
 * 输入区附件：**只持有服务端草稿图片的引用**。
 *
 * <p>为什么不再持有 {@code File}：正文与图片的权威在服务端草稿，前端留一份 File 就会出现
 * 「界面有图、草稿没图」的第二真源；重新进会话时也没法把上次的图还回来。</p>
 *
 * <p>预览地址分两类：刚上传的用本地 objectURL（即时可见、零请求），从草稿载入的用服务端地址
 * （跨刷新一直有效）。因此释放时**只 revoke 自己创建的那些**。</p>
 */
export interface ChatDraftAttachment {
  id: string;
  name: string;
  preview: string;
}

export interface ChatImageAttachmentOptions {
  /** 把文件传到当前会话的草稿；返回 null 表示失败（实现方已记原因）。 */
  uploadImage: (file: File) => Promise<DraftImageRef | null>;
}

/** 与后端 lingxi.chat.input-max-chars 默认值一致：接口还没回来时用它，避免输入框此刻无限制。 */
export const DEFAULT_INPUT_MAX_CHARS = 200_000;

export function useChatImageAttachments(options: ChatImageAttachmentOptions) {
  const attachments = ref<ChatDraftAttachment[]>([]);
  /** 本模块创建的 objectURL：清空/移除时只 revoke 这些，服务端地址不动。 */
  const objectUrls = new Set<string>();
  const maxImages = ref<number | null>(null);
  /**
   * 输入框正文上限。接口未返回时用兜底值而不是 null：
   * textarea 的 maxlength 不能是 undefined/null，否则等于没有限制。
   */
  const maxInputChars = ref<number>(DEFAULT_INPUT_MAX_CHARS);
  const limitsLoading = ref(false);
  const limitsError = ref('');
  const attachmentError = ref('');
  const uploading = ref(0);
  const canAttach = computed(() => maxImages.value !== null && !limitsLoading.value);

  const loadLimits = async () => {
    limitsLoading.value = true;
    limitsError.value = '';
    try {
      const result = await AgentAPI.chatLimits();
      const limit = result.data?.maxImages;
      if (!isOk(result.code) || !Number.isSafeInteger(limit) || limit == null || limit < 1) {
        throw new Error(result.errMsg || t('attachment.limitsReadFailed'));
      }
      maxImages.value = limit;
      const inputLimit = result.data?.maxInputChars;
      if (inputLimit != null && Number.isSafeInteger(inputLimit) && inputLimit > 0) {
        maxInputChars.value = inputLimit;
      }
    } catch (error) {
      maxImages.value = null;
      limitsError.value = error instanceof Error ? error.message : t('attachment.limitsReadFailed');
    } finally {
      limitsLoading.value = false;
    }
  };

  /** 创建并登记一个本地预览地址。 */
  const createPreview = (file: File): string => {
    const url = URL.createObjectURL(file);
    objectUrls.add(url);
    return url;
  };

  /** 只释放本模块创建的地址：服务端地址 revoke 不掉，也不该 revoke。 */
  const releasePreview = (preview: string): void => {
    if (!objectUrls.has(preview)) return;
    URL.revokeObjectURL(preview);
    objectUrls.delete(preview);
  };

  /**
   * 添加图片：**立即上传**，拿到草稿图片 id 后才进列表。
   *
   * <p>失败的图不进列表（否则界面上有图、发送时没有 id，等于静默丢图），
   * 用一条中文提示告诉用户重试。</p>
   *
   * @returns 与入参一一对齐的上传结果：成功是该图的草稿引用，失败是 null。
   *          对齐很关键 —— 调用方（队列编辑回填）要按位置建立「队列附件 ↔ 草稿图片」对应表。
   */
  const addImages = async (files: File[]): Promise<(DraftImageRef | null)[]> => {
    attachmentError.value = '';
    if (!canAttach.value) {
      attachmentError.value = t('attachment.uploadUnavailable');
      return files.map(() => null);
    }
    const images = files.filter(file => file.type.startsWith('image/'));
    if (images.length !== files.length) {
      attachmentError.value = t('attachment.imagesOnly');
      return files.map(() => null);
    }
    const limit = maxImages.value ?? 0;
    if (attachments.value.length + images.length > limit) {
      attachmentError.value = t('attachment.tooMany', {max: limit});
      return files.map(() => null);
    }
    const uploaded: (DraftImageRef | null)[] = [];
    for (const file of images) {
      const preview = createPreview(file);
      uploading.value += 1;
      try {
        const result = await options.uploadImage(file);
        if (!result) {
          releasePreview(preview);
          attachmentError.value = t('attachment.uploadFailed');
          uploaded.push(null);
          continue;
        }
        const ref: DraftImageRef = {id: result.id, name: result.name || file.name};
        attachments.value.push({id: ref.id, name: ref.name, preview});
        uploaded.push(ref);
      } finally {
        uploading.value -= 1;
      }
    }
    return uploaded;
  };

  /** 移除只作用于界面列表：草稿以保存时的列表为准，不必单独调删图接口。 */
  const removeImage = (index: number) => {
    const [removed] = attachments.value.splice(index, 1);
    if (removed) releasePreview(removed.preview);
    attachmentError.value = '';
  };

  const clearImages = () => {
    attachments.value.forEach(image => releasePreview(image.preview));
    attachments.value = [];
    attachmentError.value = '';
  };

  /**
   * 用草稿里的图片替换附件列表（载入草稿时调用）。
   *
   * @param makeUrl 由调用方按会话 id 生成服务端浏览地址
   */
  const applyDraftImages = (images: DraftImageRef[], makeUrl: (image: DraftImageRef) => string): void => {
    clearImages();
    attachments.value = images.map(image => ({id: image.id, name: image.name, preview: makeUrl(image)}));
  };

  /** 当前附件引用（写回草稿、发送命令都用它，字段就是草稿契约本身）。 */
  const toRefs = (): DraftImageRef[] => attachments.value.map(({id, name}) => ({id, name}));

  return {
    attachments, maxImages, maxInputChars, limitsLoading, limitsError, attachmentError, uploading, canAttach,
    loadLimits, addImages, removeImage, clearImages, applyDraftImages, toRefs,
  };
}
