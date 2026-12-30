import {computed, onBeforeUnmount, ref, watch} from 'vue';
import type {WorkspaceDirEntry} from '../types/filePreview';
import {resolveBackendOrigin} from '../utils/apiConfig';
import {t} from '../i18n';

/** 一个已加载目录的节点：children 就是它的直接子项（分页拼接），展开态另存。 */
interface DirNode {
  children: WorkspaceDirEntry[];
  loaded: boolean;
  loading: boolean;
  /** 该目录还能翻出来的剩余条数（主进程分页口径），0 表示已到底。 */
  remain: number;
  loadingMore: boolean;
}

/** 树的一行（扁平化后的渲染单位，避免递归组件）。 */
export interface FileTreeRow extends WorkspaceDirEntry {
  depth: number;
  expanded: boolean;
  loading: boolean;
  /** 展开后确实没有子项时补的占位行，`dir=false` 的文件不会带。 */
  placeholder: boolean;
  /** 「显示更多」行：点了加载这个目录的下一页，`parentPath` 才是它所属目录。 */
  more: boolean;
  parentPath: string;
  /** 「显示更多」行右侧的剩余条数。 */
  remain?: number;
}

const SEARCH_DEBOUNCE_MS = 260;

export interface UseWorkspaceFileTreeOptions {
  /** 当前已选定的项目工作目录：新会话尚未落库 sessionId 时，凭它判断是否应按需绑定草稿会话。 */
  workspaceDir?: () => string | null | undefined;
  /** 按需为当前工作区绑定/获取持久化草稿会话，返回新 sessionId。 */
  ensureSession?: () => Promise<string | null | undefined>;
}

/**
 * 工作区目录树状态：懒加载子目录 + 展开态 + 筛选搜索。
 *
 * <p>目录按需列，不在挂载时整棵遍历 —— 大仓库整棵遍历要几秒，还会把 IPC 堵住。
 * 筛选走主进程递归搜索而不是过滤已加载节点，否则「筛选文件」只能命中已经展开过的目录。</p>
 */
export function useWorkspaceFileTree(
  sessionId: () => string,
  options?: UseWorkspaceFileTreeOptions,
) {
  const nodes = ref<Record<string, DirNode>>({});
  const expanded = ref<Record<string, boolean>>({});
  const rootLoading = ref(false);
  const rootError = ref('');
  /** 根目录超过单目录可浏览上限（主进程只列前 N 条）。 */
  const rootCapped = ref(false);
  const keyword = ref('');
  const searchResults = ref<WorkspaceDirEntry[]>([]);
  const searchTruncated = ref(false);
  /** 搜索时间预算用尽：结果可能不全，界面要说一句。 */
  const searchPartial = ref(false);
  const searching = ref(false);

  let searchTimer = 0;
  /** 每次重置自增：晚到的旧请求结果直接丢掉，不能覆盖新会话的树。 */
  let generation = 0;

  const baseUrl = (): string => resolveBackendOrigin();

  /** 节点只能通过 ref 整体写回：拿原对象再改字段不会触发响应式，树会一直空着。 */
  const patchNode = (dirPath: string, patch: Partial<DirNode>): void => {
    const base: DirNode = nodes.value[dirPath] ?? {children: [], loaded: false, loading: false, remain: 0, loadingMore: false};
    nodes.value[dirPath] = {...base, ...patch};
  };

  /**
   * 拉目录的一页。
   *
   * <p>`offset` 由已加载条数决定，首屏与「显示更多」共用同一段请求逻辑，
   * 区别只在首屏替换 children、翻页追加。</p>
   */
  const listDir = async (dirPath: string, offset = 0): Promise<void> => {
    const node = nodes.value[dirPath];
    if (node?.loading || node?.loadingMore) return;
    if (offset === 0 && node?.loaded) return;
    let session = String(sessionId() ?? '').trim();
    const client = window.desktopAPI;
    if (!client?.listPreviewDir) {
      rootError.value = t('fileBrowser.desktopRequired');
      return;
    }
    const current = generation;
    patchNode(dirPath, offset === 0 ? {loading: true} : {loadingMore: true});
    try {
      if (!session) {
        const workspaceDir = String(options?.workspaceDir?.() ?? '').trim();
        if (!workspaceDir || !options?.ensureSession) {
          rootError.value = t('fileBrowser.noWorkspace');
          return;
        }
        const ensured = await options.ensureSession();
        if (current !== generation) return;
        session = String(ensured ?? sessionId() ?? '').trim();
        if (!session) {
          rootError.value = t('fileBrowser.noWorkspace');
          return;
        }
      }
      const result = await client.listPreviewDir({sessionId: session, baseUrl: baseUrl(), path: dirPath, offset});
      if (current !== generation) return;
      if (!result.ok) throw new Error(result.error);
      const merged = offset === 0
        ? result.data.entries
        : [...(nodes.value[dirPath]?.children ?? []), ...result.data.entries];
      patchNode(dirPath, {
        children: merged,
        loaded: true,
        remain: Math.max(result.data.total - merged.length, 0)
      });
      if (dirPath === '') rootCapped.value = result.data.capped;
      rootError.value = '';
    } catch (error) {
      if (current !== generation) return;
      const message = error instanceof Error ? error.message : t('fileBrowser.listFailed');
      if (dirPath === '') rootError.value = message;
    } finally {
      if (current === generation) patchNode(dirPath, {loading: false, loadingMore: false});
    }
  };

  /** 加载某个目录的下一页：偏移就是已经拿到的条数。 */
  const loadMore = (dirPath: string): void => {
    const node = nodes.value[dirPath];
    if (!node?.loaded || node.remain <= 0) return;
    void listDir(dirPath, node.children.length);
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
      searchPartial.value = false;
      searching.value = false;
      return;
    }
    const session = String(sessionId() ?? '');
    const client = window.desktopAPI;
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
      searchPartial.value = result.data.partial;
    } catch {
      if (current === generation) {
        searchResults.value = [];
        searchPartial.value = false;
      }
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
        ...entry, depth: 0, expanded: false, loading: false, placeholder: false, more: false, parentPath: ''
      }));
    }
    const result: FileTreeRow[] = [];
    const walk = (dirPath: string, depth: number): void => {
      const node = nodes.value[dirPath];
      if (!node?.loaded) return;
      for (const entry of node.children) {
        const open = entry.dir && !!expanded.value[entry.path];
        const child = entry.dir ? nodes.value[entry.path] : undefined;
        result.push({
          ...entry, depth, expanded: open, loading: !!child?.loading, placeholder: false, more: false, parentPath: ''
        });
        if (!open) continue;
        if (child?.loaded && child.children.length === 0) {
          result.push({
            name: t('fileBrowser.emptyDir'),
            path: `${entry.path}/`,
            dir: false,
            depth: depth + 1,
            expanded: false,
            loading: false,
            placeholder: true,
            more: false,
            parentPath: ''
          });
          continue;
        }
        walk(entry.path, depth + 1);
      }
      // 「显示更多」挂在所属目录的末尾：翻页不新增节点，只把这一行往下推
      if (node.remain > 0) {
        result.push({
          name: t('fileBrowser.loadMore'),
          path: `more:${dirPath}`,
          dir: false,
          depth,
          expanded: false,
          loading: !!node.loadingMore,
          placeholder: false,
          more: true,
          parentPath: dirPath,
          remain: node.remain
        });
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
    const current = generation;
    nodes.value = {};
    expanded.value = {};
    keyword.value = '';
    searchResults.value = [];
    searchTruncated.value = false;
    searchPartial.value = false;
    rootError.value = '';
    rootCapped.value = false;
    rootLoading.value = true;
    void listDir('').finally(() => {
      if (current === generation) rootLoading.value = false;
    });
  };

  const reload = (): void => {
    reset();
  };

  watch(
    [sessionId, () => String(options?.workspaceDir?.() ?? '').trim()],
    reset,
    {immediate: true},
  );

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
    searchPartial,
    rootLoading,
    rootError,
    rootCapped,
    isEmpty,
    toggleDir,
    loadMore,
    reload
  };
}
