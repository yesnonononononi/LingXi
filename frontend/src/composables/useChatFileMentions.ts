import {computed, onBeforeUnmount, ref, watch, type ComputedRef, type Ref} from 'vue';
import type {WorkspaceDirEntry} from '../types/filePreview';
import type {DraftImageRef} from '../services/draft';
import {getApiBaseUrl} from '../utils/apiConfig';
import {t} from '../i18n';
import {composeMessageWithDocuments, createPastedDocument, type PastedDocument} from '../utils/pastedDocument';
import {
  classifyLocalFile,
  composeMentionPathBlocks,
  isAbsoluteLocalPath,
  isSupportedMentionImage,
  resolveFileMentionQuery,
  type MentionedWorkspaceFile,
  type MentionPathReference,
} from '../utils/fileMention';

export interface UseChatFileMentionsOptions {
  sessionId: () => string | number | null | undefined;
  workspaceId: () => string | number | null | undefined;
  maxInputChars: Ref<number>;
  maxImages: Ref<number | null>;
  canAttachImages: ComputedRef<boolean>;
  currentImageCount: () => number;
  uploadDraftImage: (file: File) => Promise<DraftImageRef | null>;
}

export type ResolveMentionsResult =
  | { ok: true; combinedText: string; uploadedImages: DraftImageRef[] }
  | { ok: false; error: string };

const SEARCH_DEBOUNCE_MS = 260;

/** 展示用路径：工作区引用保持相对路径，本机绝对路径只留文件名（整条 `C:\...` 塞进提示词/卡片没法读）。 */
function displayPathOf(path: string): string {
  if (!isAbsoluteLocalPath(path)) return path;
  const segments = path.split(/[\\/]/).filter(Boolean);
  return segments[segments.length - 1] ?? path;
}

/**
 * 管理输入区 `@` 文件搜索菜单、已选文件列表及发送前统一读盘/校验链路。
 *
 * <p>文件正文与图片字节只在发送时按路径现读，输入区仅持有工作区相对路径，
 * 确保发出的永远是磁盘最新状态，同时避免选中瞬间阻塞输入。</p>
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
  const resolveError = ref('');

  let searchTimer: ReturnType<typeof setTimeout> | undefined;
  let searchGeneration = 0;

  const baseUrl = (): string => (typeof window !== 'undefined' ? getApiBaseUrl() || window.location.origin : '');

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
    resolveError.value = '';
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

  const addFile = (entry: {path: string; name: string}): void => {
    resolveError.value = '';
    if (mentionedFiles.value.some(item => item.path === entry.path)) return;
    mentionedFiles.value.push({
      path: entry.path,
      name: entry.name,
      kind: isSupportedMentionImage(entry.path) ? 'image' : 'file',
    });
  };

  /**
   * 系统文件选择器/拖拽拿到的本机文件：取绝对路径后并入引用列表。
   *
   * <p>与 `@` 搜索共用同一份 `mentionedFiles`，发送时走同一条 `resolveForSend` —— 文本文件内联成文档块、
   * 超过 100 KB 给绝对路径、图片仍走草稿上传。路径只能由 preload 的 `pathForFile` 取（渲染层没有 `File.path`），
   * 取不到就是浏览器环境，直接给桌面端提示。</p>
   */
  const addLocalFiles = (files: File[]): File[] => {
    resolveError.value = '';
    // 先按扩展名分流：图片回给调用方走草稿上传，根本不需要路径。
    const images = files.filter(file => classifyLocalFile(file.name) === 'image');
    const texts = files.filter(file => classifyLocalFile(file.name) === 'file');
    if (texts.length === 0) return images;
    const pathForFile = typeof window !== 'undefined' ? window.electronAPI?.pathForFile : undefined;
    if (!pathForFile) {
      resolveError.value = t('chat.input.fileMentionDesktopRequired');
      return images;
    }
    for (const file of texts) {
      const path = pathForFile(file);
      if (!path) {
        resolveError.value = t('chat.input.fileMentionDesktopRequired');
        continue;
      }
      addFile({path, name: file.name || displayPathOf(path)});
    }
    return images;
  };

  const removeFile = (index: number): void => {
    mentionedFiles.value.splice(index, 1);
    resolveError.value = '';
  };

  const clearFiles = (): void => {
    mentionedFiles.value = [];
    resolveError.value = '';
  };

  const resolveForSend = async (
    baseText: string,
    existingDocs: PastedDocument[]
  ): Promise<ResolveMentionsResult> => {
    if (mentionedFiles.value.length === 0) {
      return {
        ok: true,
        combinedText: composeMessageWithDocuments(baseText, existingDocs),
        uploadedImages: [],
      };
    }
    if (resolving.value) {
      return { ok: false, error: t('chat.input.fileMentionResolving') };
    }
    const client = typeof window !== 'undefined' ? window.electronAPI : undefined;
    const sid = normalizeId(options.sessionId());
    const wid = normalizeId(options.workspaceId());
    const textEntries = mentionedFiles.value.filter(item => item.kind === 'file');
    const imageEntries = mentionedFiles.value.filter(item => item.kind === 'image');

    if (textEntries.length > 0 && !client?.readMentionFile) {
      const err = t('chat.input.fileMentionDesktopRequired');
      resolveError.value = err;
      return { ok: false, error: err };
    }
    if (imageEntries.length > 0 && !client?.readWorkspaceImage) {
      const err = t('chat.input.fileMentionDesktopRequired');
      resolveError.value = err;
      return { ok: false, error: err };
    }

    if (imageEntries.length > 0) {
      if (!options.canAttachImages.value) {
        const err = t('attachment.uploadUnavailable');
        resolveError.value = err;
        return { ok: false, error: err };
      }
      const limit = options.maxImages.value ?? 0;
      if (options.currentImageCount() + imageEntries.length > limit) {
        const err = t('chat.input.fileMentionImageTooMany', { max: limit });
        resolveError.value = err;
        return { ok: false, error: err };
      }
    }

    resolving.value = true;
    resolveError.value = '';
    try {
      const inlineDocs: PastedDocument[] = [];
      const pathRefs: MentionPathReference[] = [];

      for (const entry of textEntries) {
        const res = await client!.readMentionFile!({
          sessionId: sid,
          workspaceId: wid,
          baseUrl: baseUrl(),
          path: entry.path,
        });
        if (!res.ok) {
          const err = `${entry.name}: ${res.error}`;
          resolveError.value = err;
          return { ok: false, error: err };
        }
        if (res.data.mode === 'inline') {
          inlineDocs.push(createPastedDocument(res.data.content, { title: displayPathOf(entry.path) }));
        } else {
          pathRefs.push({
            displayPath: displayPathOf(entry.path),
            absolutePath: res.data.path,
            size: res.data.size,
          });
        }
      }

      const pathBlock = composeMentionPathBlocks(pathRefs);
      const textWithRefs = pathBlock ? (baseText ? `${baseText}\n\n${pathBlock}` : pathBlock) : baseText;
      const combinedText = composeMessageWithDocuments(textWithRefs, [...existingDocs, ...inlineDocs]);
      if (combinedText.length > options.maxInputChars.value) {
        const err = t('chat.input.fileMentionTooLargeChars', {
          count: combinedText.length,
          max: options.maxInputChars.value,
        });
        resolveError.value = err;
        return { ok: false, error: err };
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
          resolveError.value = err;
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
          resolveError.value = err;
          return { ok: false, error: err };
        }
        uploadedImages.push(ref);
      }

      return { ok: true, combinedText, uploadedImages };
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
    resolveError,
    open,
    close,
    syncWithInput,
    navigate,
    addFile,
    addLocalFiles,
    removeFile,
    clearFiles,
    resolveForSend,
  };
}
