import {computed, ref, watch} from 'vue';
import {chatApi} from '../../services/chat';
import type {SessionSearchHit} from '../../types/chat';

/** 防抖时长（ms）：合并连续击键，避免打满后端搜索并发与连接池。 */
const SEARCH_DEBOUNCE_MS = 250;
/** 单次侧栏搜索最多展示的会话数，避免高频词渲染过多 DOM。 */
const SEARCH_RESULT_LIMIT = 50;

export interface SidebarSessionSearchOptions {
  /** 清空搜索词或关闭搜索栏时通知宿主收起消息定位条。 */
  onClear?: () => void;
}

/**
 * 侧栏会话搜索状态机：防抖请求 + AbortController 取消在途请求 + 序号防乱序覆盖。
 */
export function useSidebarSessionSearch(options: SidebarSessionSearchOptions = {}) {
  const isSearchOpen = ref(false);
  const query = ref('');
  const results = ref<SessionSearchHit[]>([]);
  const loading = ref(false);
  const error = ref('');

  const trimmedQuery = computed(() => query.value.trim());
  const isSearching = computed(() => trimmedQuery.value.length > 0);

  let debounceTimer: ReturnType<typeof setTimeout> | null = null;
  let controller: AbortController | null = null;
  let requestSeq = 0;

  const cancelPending = (): void => {
    if (debounceTimer !== null) {
      clearTimeout(debounceTimer);
      debounceTimer = null;
    }
    if (controller) {
      controller.abort();
      controller = null;
    }
  };

  const resetResults = (): void => {
    requestSeq++;
    cancelPending();
    results.value = [];
    loading.value = false;
    error.value = '';
  };

  const runSearch = async (keyword: string, seq: number): Promise<void> => {
    controller?.abort();
    const nextController = new AbortController();
    controller = nextController;
    loading.value = true;
    error.value = '';

    try {
      const res = await chatApi.searchSessions(keyword, SEARCH_RESULT_LIMIT, nextController.signal);
      if (seq !== requestSeq) return;
      if (res.ok) {
        results.value = res.data;
        error.value = '';
      } else {
        results.value = [];
        error.value = res.error;
      }
    } catch (err) {
      // 主动取消的旧请求直接静默丢弃，不覆盖新查询状态。
      if (nextController.signal.aborted || seq !== requestSeq) return;
      results.value = [];
      error.value = err instanceof Error ? err.message : '';
    } finally {
      if (seq === requestSeq) {
        loading.value = false;
        if (controller === nextController) controller = null;
      }
    }
  };

  watch(trimmedQuery, (next) => {
    if (!next) {
      resetResults();
      options.onClear?.();
      return;
    }
    cancelPending();
    const seq = ++requestSeq;
    loading.value = true;
    error.value = '';
    debounceTimer = setTimeout(() => {
      debounceTimer = null;
      void runSearch(next, seq);
    }, SEARCH_DEBOUNCE_MS);
  });

  const clearQuery = (): void => {
    if (!query.value) {
      resetResults();
      options.onClear?.();
      return;
    }
    query.value = '';
  };

  const toggleSearch = (): void => {
    isSearchOpen.value = !isSearchOpen.value;
    if (!isSearchOpen.value) {
      clearQuery();
    }
  };

  const dispose = (): void => {
    requestSeq++;
    cancelPending();
  };

  return {
    isSearchOpen,
    query,
    trimmedQuery,
    isSearching,
    results,
    loading,
    error,
    toggleSearch,
    clearQuery,
    dispose,
  };
}
