import {computed, onBeforeUnmount, ref} from 'vue';
import {resolveBackendOrigin} from '../utils/apiConfig';
import {createLocalId} from '../utils/ids';
import {t} from '../i18n';
import {toFilePreviewIpcRequest} from '../types/filePreview';
import type {FilePreviewData, FilePreviewOpenRequest, FilePreviewPayload, FilePreviewTab} from '../types/filePreview';

/**
 * 把主进程返回的读取结果转成面板持有的形态。
 *
 * <p>图片在这里变成 blob URL：字节只在本次调用里活一次，之后既不留内存也不进 DOM 文本。
 * URL 的创建权归本 composable，撤销权也归它（见 `releaseTabData` 的三处调用）。</p>
 */
const toTabData = (payload: FilePreviewPayload): FilePreviewData => {
  if (payload.kind !== 'image') return payload;
  const bytes = payload.bytes instanceof Uint8Array
    ? payload.bytes
    : new Uint8Array(payload.bytes as unknown as ArrayLike<number>);
  return {
    kind: 'image',
    path: payload.path,
    mime: payload.mime,
    size: payload.size,
    // slice() 复制一份：既脱开 IPC 传来的可共享 buffer，也是 Blob 唯一稳妥的入参形态
    objectUrl: URL.createObjectURL(new Blob([bytes.slice()], {type: payload.mime})),
    watchId: payload.watchId,
  };
};

/** 释放标签持有的图片 URL；文本结果没有可释放的东西。 */
const releaseTabData = (data?: FilePreviewData): void => {
  if (data?.kind === 'image' && data.objectUrl) URL.revokeObjectURL(data.objectUrl);
};

export function useFilePreview() {
  const fileTabs = ref<FilePreviewTab[]>([]);
  const activeFileId = ref('');
  const filePreviewOpen = ref(false);
  const activeFile = computed(() => fileTabs.value.find(tab => tab.id === activeFileId.value));
  let unsubscribe: (() => void) | undefined;
  const pendingRefreshes = new Set<string>();
  /** 行定位请求的序号：单调递增，保证「再点一次同一个链接」仍是一次新的定位请求。 */
  let lineAnchorSeq = 0;

  const refreshFile = async (tab: FilePreviewTab) => {
    if (tab.loading) {
      pendingRefreshes.add(tab.request.watchKey);
      return;
    }
    tab.loading = true;
    tab.error = '';
    try {
      const api = window.desktopAPI;
      if (!api?.previewFile) throw new Error(t('filePreview.desktopRequired'));
      const result = await api.previewFile(toFilePreviewIpcRequest(tab.request));
      if (!result.ok) throw new Error(result.error);
      // 关闭标签后到达的读取结果必须释放监听，不能重新打开已关闭的文件。
      if (!fileTabs.value.includes(tab)) {
        if (result.data.watchId) void api.unwatchFile?.(result.data.watchId);
        return;
      }
      if (tab.data?.watchId && tab.data.watchId !== result.data.watchId) void api.unwatchFile?.(tab.data.watchId);
      releaseTabData(tab.data);
      tab.data = toTabData(result.data);
    } catch (error) {
      tab.error = error instanceof Error ? error.message : t('filePreview.readFailed');
    } finally {
      tab.loading = false;
      if (pendingRefreshes.delete(tab.request.watchKey) && fileTabs.value.includes(tab)) void refreshFile(tab);
    }
  };

  const openFilePreview = (target: FilePreviewOpenRequest) => {
    const {sessionId, path, edit, gitDiff, review, line, endLine, source} = target;
    // 主进程需要完整地址，才能和开发页面走同一个 Vite 代理。
    const baseUrl = resolveBackendOrigin();
    const normalizedPath = path.replace(/\\/g, '/');
    const isAbsolute = /^(?:[a-zA-Z]:[\\/]|\\\\|\/)/.test(path);
    const id = isAbsolute
      ? `abs:${normalizedPath.toLowerCase()}`
      : `${baseUrl}:${sessionId}:${normalizedPath.toLowerCase()}`;
    let tab = fileTabs.value.find(item => item.id === id);
    if (!tab) {
      if (fileTabs.value.length >= 12) closeFileTab(fileTabs.value[0]!.id);
      fileTabs.value.push({
        id, name: normalizedPath.split('/').pop() || path,
        request: {
          sessionId: sessionId != null ? String(sessionId) : '',
          path, baseUrl, watchKey: createLocalId('file-watch'), edit, gitDiff, review
        },
        loading: false, error: '',
      });
      tab = fileTabs.value[fileTabs.value.length - 1]!;
    } else {
      // 同一文件可能被多次编辑：以最后一次打开的编辑上下文为准，传空即回到「只看文件」。
      tab.request.edit = edit;
      // Git 差异上下文同理：同一文件可能在「更改」与「已暂存」间切换查看。
      tab.request.gitDiff = gitDiff;
      // 同轮清单同理：从另一轮的同名文件点进来，右侧列表必须换成那一轮的，不能还挂着旧轮次。
      tab.request.review = review;
    }
    if (line && line >= 1) {
      const start = Math.floor(line);
      const end = endLine && endLine >= start ? Math.floor(endLine) : undefined;
      // 序号自增：同一个链接连点两次也要重新滚回那一行，不能因为「值没变」被 watch 忽略。
      tab.lineAnchor = {
        line: start,
        ...(end ? {endLine: end} : {}),
        ...(source ? {source} : {}),
        seq: ++lineAnchorSeq,
      };
    } else {
      // 不带行定位重新打开同一文件时清除旧锚点，避免上次区间常亮残留。
      tab.lineAnchor = undefined;
    }
    activeFileId.value = id;
    filePreviewOpen.value = true;
    if (!unsubscribe && window.desktopAPI?.onFileChanged) {
      unsubscribe = window.desktopAPI.onFileChanged(({ watchId }) => {
        const changed = fileTabs.value.find(item => item.data?.watchId === watchId);
        if (changed) void refreshFile(changed);
      });
    }
    void refreshFile(tab);
  };

  const closeFileTab = (id: string) => {
    const index = fileTabs.value.findIndex(tab => tab.id === id);
    const tab = fileTabs.value[index];
    if (!tab) return;
    if (tab.data?.watchId) void window.desktopAPI?.unwatchFile?.(tab.data.watchId);
    releaseTabData(tab.data);
    fileTabs.value.splice(index, 1);
    if (activeFileId.value === id) activeFileId.value = fileTabs.value[Math.min(index, fileTabs.value.length - 1)]?.id ?? '';
    if (!fileTabs.value.length) filePreviewOpen.value = false;
  };

  const runFileAction = async (action: 'open' | 'reveal') => {
    const tab = activeFile.value;
    if (!tab) return;
    try {
      const handler = action === 'open' ? window.desktopAPI?.openFile : window.desktopAPI?.revealFile;
      if (!handler) throw new Error(t('filePreview.operationDesktopRequired'));
      const result = await handler(toFilePreviewIpcRequest(tab.request));
      if (!result.ok) throw new Error(result.error);
      tab.error = '';
    } catch (error) {
      tab.error = error instanceof Error ? error.message : t('filePreview.operationFailed');
    }
  };

  onBeforeUnmount(() => {
    unsubscribe?.();
    for (const tab of fileTabs.value) {
      if (tab.data?.watchId) void window.desktopAPI?.unwatchFile?.(tab.data.watchId);
      releaseTabData(tab.data);
    }
    fileTabs.value = [];
  });

  return { fileTabs, activeFileId, activeFile, filePreviewOpen, openFilePreview, closeFileTab, refreshFile, runFileAction };
}
