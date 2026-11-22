import {computed, onBeforeUnmount, ref, watch} from 'vue';
import type {WorkspaceDirEntry} from '../types/filePreview';
import {getApiBaseUrl} from '../utils/apiConfig';
import {t} from '../i18n';

/** 一个已加载目录的节点：children 就是它的直接子项，展开态另存。 */
interface DirNode {
  children: WorkspaceDirEntry[];
  loaded: boolean;
  loading: boolean;
}

/** 树的一行（扁平化后的渲染单位，避免递归组件）。 */
export interface FileTreeRow extends WorkspaceDirEntry {
  depth: number;
  expanded: boolean;
  loading: boolean;
  /** 展开后确实没有子项时补的占位行，`dir=false` 的文件不会带。 */
  placeholder: boolean;
}

const SEARCH_DEBOUNCE_MS = 260;

/**
 * 工作区目录树状态：懒加载子目录 + 展开态 + 筛选搜索。
 *
 * <p>目录按需列，不在挂载时整棵遍历 —— 大仓库整棵遍历要几秒，还会把 IPC 堵住。
 * 筛选走主进程递归搜索而不是过滤已加载节点，否则「筛选文件」只能命中已经展开过的目录。</p>
 */
export function useWorkspaceFileTree(sessionId: () => string) {
  const nodes = ref<Record<string, DirNode>>({});
  const expanded = ref<Record<string, boolean>>({});
  const rootLoading = ref(false);
  const rootError = ref('');
  const rootTruncated = ref(false);
  const keyword = ref('');
  const searchResults = ref<WorkspaceDirEntry[]>([]);
  const searchTruncated = ref(false);
  const searching = ref(false);

  let searchTimer = 0;
  /** 每次重置自增：晚到的旧请求结果直接丢掉，不能覆盖新会话的树。 */
  let generation = 0;

  const baseUrl = (): string => getApiBaseUrl() || window.location.origin;

  /** 节点只能通过 ref 整体写回：拿原对象再改字段不会触发响应式，树会一直空着。 */
  const patchNode = (dirPath: string, patch: Partial<DirNode>): void => {
    const base: DirNode = nodes.value[dirPath] ?? {children: [], loaded: false, loading: false};
    nodes.value[dirPath] = {...base, ...patch};
  };

  const listDir = async (dirPath: string): Promise<void> => {
    const node = nodes.value[dirPath];
    if (node?.loading || node?.loaded) return;
    const session = String(sessionId() ?? '');
    const client = window.electronAPI;
    if (!session) {
      rootError.value = t('fileBrowser.noWorkspace');
      return;
    }
    if (!client?.listPreviewDir) {
      rootError.value = t('fileBrowser.desktopRequired');
      return;
    }
    const current = generation;
    patchNode(dirPath, {loading: true});
    try {
      const result = await client.listPreviewDir({sessionId: session, baseUrl: baseUrl(), path: dirPath});
      if (current !== generation) return;
      if (!result.ok) throw new Error(result.error);
      patchNode(dirPath, {children: result.data.entries, loaded: true});
      if (dirPath === '') rootTruncated.value = result.data.truncated;
      rootError.value = '';
    } catch (error) {
      if (current !== generation) return;
      const message = error instanceof Error ? error.message : t('fileBrowser.listFailed');
      if (dirPath === '') rootError.value = message;
    } finally {
      if (current === generation) patchNode(dirPath, {loading: false});
    }
  };

  const toggleDir = (dirPath: string): void => {
    const isOpen = !!expanded.value[dirPath];
    if (isOpen) {
      expanded.value[dirPath] = false;
      return;
    }
    expanded.value[dirPath] = true;
    void listDir(dirPath);
  };

  const isSearching = computed<boolean>(() => keyword.value.trim().length > 0);

  const runSearch = async (): Promise<void> => {
    const value = keyword.value.trim();
    if (!value) {
      searchResults.value = [];
      searchTruncated.value = false;
      searching.value = false;
      return;
    }
    const session = String(sessionId() ?? '');
    const client = window.electronAPI;
    if (!session || !client?.searchPreviewFiles) {
      searchResults.value = [];
      return;
    }
    const current = generation;
    searching.value = true;
    try {
      const result = await client.searchPreviewFiles({sessionId: session, baseUrl: baseUrl(), keyword: value});
      if (current !== generation || keyword.value.trim() !== value) return;
      if (!result.ok) throw new Error(result.error);
      searchResults.value = result.data.results;
      searchTruncated.value = result.data.truncated;
    } catch {
      if (current === generation) searchResults.value = [];
    } finally {
      if (current === generation) searching.value = false;
    }
  };

  watch(keyword, () => {
    window.clearTimeout(searchTimer);
    searchTimer = window.setTimeout(() => void runSearch(), SEARCH_DEBOUNCE_MS);
  });

  const rows = computed<FileTreeRow[]>(() => {
    if (isSearching.value) {
      return searchResults.value.map(entry => ({
        ...entry, depth: 0, expanded: false, loading: false, placeholder: false
      }));
    }
    const result: FileTreeRow[] = [];
    const walk = (dirPath: string, depth: number): void => {
      const node = nodes.value[dirPath];
      if (!node?.loaded) return;
      for (const entry of node.children) {
        const open = entry.dir && !!expanded.value[entry.path];
        const child = entry.dir ? nodes.value[entry.path] : undefined;
        result.push({...entry, depth, expanded: open, loading: !!child?.loading, placeholder: false});
        if (!open) continue;
        if (child?.loaded && child.children.length === 0) {
          result.push({
            name: t('fileBrowser.emptyDir'),
            path: `${entry.path}/`,
            dir: false,
            depth: depth + 1,
            expanded: false,
            loading: false,
            placeholder: true
          });
          continue;
        }
        walk(entry.path, depth + 1);
      }
    };
    walk('', 0);
    return result;
  });

  const isEmpty = computed<boolean>(() =>
    !rootLoading.value && !rootError.value && !isSearching.value && (nodes.value['']?.loaded ?? false)
      && rows.value.length === 0);

  const reset = (): void => {
    generation += 1;
    nodes.value = {};
    expanded.value = {};
    keyword.value = '';
    searchResults.value = [];
    searchTruncated.value = false;
    rootError.value = '';
    rootTruncated.value = false;
    rootLoading.value = true;
    void listDir('').finally(() => { rootLoading.value = false; });
  };

  const reload = (): void => {
    reset();
  };

  watch(sessionId, reset, {immediate: true});

  onBeforeUnmount(() => {
    window.clearTimeout(searchTimer);
    generation += 1;
  });

  return {
    rows,
    keyword,
    isSearching,
    searching,
    searchTruncated,
    rootLoading,
    rootError,
    rootTruncated,
    isEmpty,
    toggleDir,
    reload
  };
}
