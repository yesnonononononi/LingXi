import {computed, onBeforeUnmount, ref, watch, type ComputedRef, type Ref} from 'vue';
import type {WorkspaceDirEntry} from '../types/filePreview';
import type {DraftImageRef, SessionAttachmentRef} from '../services/draft';
import {resolveBackendOrigin} from '../utils/apiConfig';
import {t} from '../i18n';
import {toast} from './useToast';
import {composeMessageWithDocuments, type PastedDocument} from '../utils/pastedDocument';
import {
  classifyLocalFile,
  isAbsoluteLocalPath,
  resolveFileMentionQuery,
  type MentionedWorkspaceFile,
} from '../utils/fileMention';

export interface UseChatFileMentionsOptions {
  sessionId: () => string | number | null | undefined;
  workspaceId: () => string | number | null | undefined;
  maxImages: Ref<number | null>;
  canAttachImages: ComputedRef<boolean>;
  currentImageCount: () => number;
  uploadDraftImage: (file: File) => Promise<DraftImageRef | null>;
  uploadAttachment: (file: File, sourcePath?: string) => Promise<SessionAttachmentRef | null>;
}

export type ResolveMentionsResult =
  | {
    ok: true;
    combinedText: string;
    uploadedImages: DraftImageRef[];
    uploadedAttachments: SessionAttachmentRef[];
  }
  | { ok: false; error: string };

const SEARCH_DEBOUNCE_MS = 260;

/** 展示用路径：工作区引用保持相对路径，本机绝对路径只留文件名。 */
function displayPathOf(path: string): string {
  if (!isAbsoluteLocalPath(path)) return path;
  const segments = path.split(/[\\/]/).filter(Boolean);
  return segments[segments.length - 1] ?? path;
}

/**
 * 管理输入区 `@` 文件搜索菜单、已选附件列表及发送前统一上传链路。
 *
 * <p>图片走草稿图片通道，文档与纯文本统一上传到 {@code POST /session/{id}/attachments}，
 * 渲染层绝不拼接或传递宿主绝对路径，也不在前端读大文档全文；`@` 引用的工作区文件只额外
 * 附带工作区相对路径（模型拿来定位，绝不带宿主盘符），本机绝对路径一律不送。</p>
 */
export function useChatFileMentions(options: UseChatFileMentionsOptions) {
  const isOpen = ref(false);
  const anchor = ref(-1);
  const query = ref('');
  const results = ref<WorkspaceDirEntry[]>([]);
  const loading = ref(false);
  const searchError = ref('');
  const truncated = ref(false);
  const partial = ref(false);
  const activeIndex = ref(0);

  const mentionedFiles = ref<MentionedWorkspaceFile[]>([]);
  const resolving = ref(false);

  let searchTimer: ReturnType<typeof setTimeout> | undefined;
  let searchGeneration = 0;

  const baseUrl = (): string => (typeof window !== 'undefined' ? resolveBackendOrigin() : '');

  const normalizeId = (value: string | number | null | undefined): string | undefined => {
    if (value == null) return undefined;
    const str = String(value).trim();
    return str === '' ? undefined : str;
  };

  const clearSearchResults = (): void => {
    results.value = [];
    truncated.value = false;
    partial.value = false;
    loading.value = false;
    activeIndex.value = 0;
  };

  const checkSearchEnvironment = (): { sid?: string; wid?: string; client: NonNullable<Window['electronAPI']> } | null => {
    const sid = normalizeId(options.sessionId());
    const wid = normalizeId(options.workspaceId());
    if (!sid && !wid) {
      clearSearchResults();
      searchError.value = t('chat.input.fileMentionNoWorkspace');
      return null;
    }
    const client = typeof window !== 'undefined' ? window.electronAPI : undefined;
    if (!client?.searchPreviewFiles) {
      clearSearchResults();
      searchError.value = t('chat.input.fileMentionDesktopRequired');
      return null;
    }
    searchError.value = '';
    return { sid, wid, client };
  };

  const runSearch = async (): Promise<void> => {
    const value = query.value.trim();
    if (!value) {
      clearSearchResults();
      return;
    }
    const env = checkSearchEnvironment();
    if (!env) return;
    const gen = ++searchGeneration;
    loading.value = true;
    try {
      const res = await env.client.searchPreviewFiles!({
        sessionId: env.sid,
        workspaceId: env.wid,
        baseUrl: baseUrl(),
        keyword: value,
      });
      if (gen !== searchGeneration || !isOpen.value || query.value.trim() !== value) return;
      if (!res.ok) {
        clearSearchResults();
        searchError.value = res.error;
        return;
      }
      results.value = res.data.results;
      truncated.value = res.data.truncated;
      partial.value = res.data.partial;
      activeIndex.value = 0;
    } catch (error) {
      if (gen !== searchGeneration || !isOpen.value) return;
      clearSearchResults();
      searchError.value = error instanceof Error ? error.message : t('fileBrowser.listFailed');
    } finally {
      if (gen === searchGeneration) loading.value = false;
    }
  };

  const open = (atAnchor: number, initialQuery = ''): void => {
    clearTimeout(searchTimer);
    searchGeneration += 1;
    anchor.value = atAnchor;
    query.value = initialQuery;
    isOpen.value = true;
    clearSearchResults();
    if (!checkSearchEnvironment()) return;
    if (initialQuery.trim()) {
      void runSearch();
    }
  };

  const close = (): void => {
    clearTimeout(searchTimer);
    searchGeneration += 1;
    isOpen.value = false;
    anchor.value = -1;
    query.value = '';
    searchError.value = '';
    clearSearchResults();
  };

  const syncWithInput = (text: string, caret: number): void => {
    if (!isOpen.value) return;
    const nextQuery = resolveFileMentionQuery(text, anchor.value, caret);
    if (nextQuery === null) {
      close();
      return;
    }
    if (nextQuery === query.value) return;
    query.value = nextQuery;
    clearTimeout(searchTimer);
    if (!nextQuery.trim()) {
      searchGeneration += 1;
      clearSearchResults();
      checkSearchEnvironment();
      return;
    }
    searchTimer = setTimeout(() => {
      void runSearch();
    }, SEARCH_DEBOUNCE_MS);
  };

  const navigate = (delta: number): void => {
    const len = results.value.length;
    if (len === 0) return;
    activeIndex.value = (activeIndex.value + delta + len) % len;
  };

  const addFile = (entry: {path: string; name: string; file?: File}): void => {
    if (mentionedFiles.value.some(item => item.path === entry.path)) return;
    mentionedFiles.value.push({
      path: entry.path,
      name: entry.name,
      kind: classifyLocalFile(entry.path || entry.name),
      ...(entry.file ? { file: entry.file } : {}),
    });
  };

  /**
   * 系统文件选择器/拖拽拿到的本机文件：图片回给草稿上传，文档与文本保留 File 随发送上传后端。
   */
  const addLocalFiles = (files: File[]): File[] => {
    const images: File[] = [];
    const pathForFile = typeof window !== 'undefined' ? window.electronAPI?.pathForFile : undefined;
    for (const file of files) {
      const kind = classifyLocalFile(file.name);
      if (kind === 'image') {
        images.push(file);
        continue;
      }
      const localPath = pathForFile?.(file);
      const dedupKey = localPath || file.name;
      addFile({
        path: dedupKey,
        name: file.name || displayPathOf(dedupKey),
        file,
      });
    }
    return images;
  };

  /** 桌面宿主原生拖拽回传的真实磁盘绝对路径：直接按路径引用登记。 */
  const addDroppedPaths = (paths: readonly string[]): void => {
    for (const raw of paths) {
      const trimmed = raw.trim();
      if (!trimmed) continue;
      addFile({
        path: trimmed,
        name: displayPathOf(trimmed),
      });
    }
  };

  const removeFile = (index: number): void => {
    mentionedFiles.value.splice(index, 1);
  };

  const clearFiles = (): void => {
    mentionedFiles.value = [];
  };

  /** 撤销待发送消息时无损回填已上传的会话文件附件引用。 */
  const restoreUploadedAttachments = (refs: SessionAttachmentRef[]): void => {
    for (const ref of refs) {
      if (!ref?.id) continue;
      if (mentionedFiles.value.some(item => item.uploadedRef?.id === ref.id || item.path === `attachment:${ref.id}`)) {
        continue;
      }
      mentionedFiles.value.push({
        path: `attachment:${ref.id}`,
        name: ref.name,
        kind: ref.kind === 'document' ? 'document' : 'text',
        uploadedRef: ref,
      });
    }
  };

  const resolveForSend = async (
    baseText: string,
    existingDocs: PastedDocument[]
  ): Promise<ResolveMentionsResult> => {
    const combinedText = composeMessageWithDocuments(baseText, existingDocs);
    if (mentionedFiles.value.length === 0) {
      return {
        ok: true,
        combinedText,
        uploadedImages: [],
        uploadedAttachments: [],
      };
    }
    if (resolving.value) {
      return { ok: false, error: t('chat.input.fileMentionResolving') };
    }
    const client = typeof window !== 'undefined' ? window.electronAPI : undefined;
    const sid = normalizeId(options.sessionId());
    const wid = normalizeId(options.workspaceId());
    const attachmentEntries = mentionedFiles.value.filter(item => item.kind !== 'image');
    const imageEntries = mentionedFiles.value.filter(item => item.kind === 'image');

    const needsWorkspaceAttachmentRead = attachmentEntries.some(item => !item.file && !item.uploadedRef);
    if (needsWorkspaceAttachmentRead && !client?.readWorkspaceAttachment) {
      const err = t('chat.input.fileMentionDesktopRequired');
      toast(err, 'danger');
      return { ok: false, error: err };
    }
    if (imageEntries.length > 0 && !client?.readWorkspaceImage) {
      const err = t('chat.input.fileMentionDesktopRequired');
      toast(err, 'danger');
      return { ok: false, error: err };
    }

    if (imageEntries.length > 0) {
      if (!options.canAttachImages.value) {
        const err = t('attachment.uploadUnavailable');
        toast(err, 'danger');
        return { ok: false, error: err };
      }
      const limit = options.maxImages.value ?? 0;
      if (options.currentImageCount() + imageEntries.length > limit) {
        const err = t('chat.input.fileMentionImageTooMany', { max: limit });
        toast(err, 'danger');
        return { ok: false, error: err };
      }
    }

    resolving.value = true;
    try {
      const uploadedAttachments: SessionAttachmentRef[] = [];
      const attachmentFiles: {file: File; sourcePath?: string}[] = [];
      for (const entry of attachmentEntries) {
        if (entry.uploadedRef) {
          uploadedAttachments.push(entry.uploadedRef);
          continue;
        }
        if (entry.file) {
          attachmentFiles.push({file: entry.file});
          continue;
        }
        const res = await client!.readWorkspaceAttachment!({
          sessionId: sid,
          workspaceId: wid,
          baseUrl: baseUrl(),
          path: entry.path,
        });
        if (!res.ok) {
          const err = `${entry.name}: ${res.error}`;
          toast(err, 'danger');
          return { ok: false, error: err };
        }
        const rawBytes = res.data.bytes instanceof Uint8Array
          ? new Uint8Array(res.data.bytes)
          : new Uint8Array(res.data.bytes as ArrayLike<number>);
        attachmentFiles.push({
          file: new File([rawBytes], res.data.name || entry.name),
          // 只有工作区内的相对路径才是模型能用的定位：本机绝对路径不往上下文里送。
          ...(isAbsoluteLocalPath(entry.path) ? {} : {sourcePath: entry.path}),
        });
      }

      for (const {file, sourcePath} of attachmentFiles) {
        const ref = await options.uploadAttachment(file, sourcePath);
        if (!ref) {
          const err = t('chat.input.fileMentionAttachmentUploadFailed', { name: file.name });
          toast(err, 'danger');
          return { ok: false, error: err };
        }
        uploadedAttachments.push(ref);
      }

      const imageFiles: File[] = [];
      for (const entry of imageEntries) {
        const res = await client!.readWorkspaceImage!({
          sessionId: sid,
          workspaceId: wid,
          baseUrl: baseUrl(),
          path: entry.path,
        });
        if (!res.ok) {
          const err = `${entry.name}: ${res.error}`;
          toast(err, 'danger');
          return { ok: false, error: err };
        }
        const rawBytes = res.data.bytes instanceof Uint8Array
          ? new Uint8Array(res.data.bytes)
          : new Uint8Array(res.data.bytes as ArrayLike<number>);
        imageFiles.push(new File([rawBytes], res.data.name || entry.name, { type: res.data.mime }));
      }

      const uploadedImages: DraftImageRef[] = [];
      for (const file of imageFiles) {
        const ref = await options.uploadDraftImage(file);
        if (!ref) {
          const err = t('chat.input.fileMentionImageUploadFailed', { name: file.name });
          toast(err, 'danger');
          return { ok: false, error: err };
        }
        uploadedImages.push(ref);
      }

      return { ok: true, combinedText, uploadedImages, uploadedAttachments };
    } finally {
      resolving.value = false;
    }
  };

  watch(() => options.workspaceId(), (next, prev) => {
    const nextId = normalizeId(next);
    const prevId = normalizeId(prev);
    if (prevId !== nextId) {
      close();
      if (prevId) clearFiles();
    }
  });

  watch(() => options.sessionId(), (next, prev) => {
    const nextId = normalizeId(next);
    const prevId = normalizeId(prev);
    if (prevId !== nextId) {
      close();
      // 从「未建会话」首次发消息认领到新 sessionId 时保留已选文件，切到其它会话才清空。
      if (prevId) clearFiles();
    }
  });

  onBeforeUnmount(() => {
    close();
  });

  const activeEntry = computed(() => results.value[activeIndex.value] ?? null);

  return {
    isOpen,
    anchor,
    query,
    results,
    loading,
    searchError,
    truncated,
    partial,
    activeIndex,
    activeEntry,
    mentionedFiles,
    resolving,
    open,
    close,
    syncWithInput,
    navigate,
    addFile,
    addLocalFiles,
    addDroppedPaths,
    removeFile,
    clearFiles,
    restoreUploadedAttachments,
    resolveForSend,
  };
}
