import {ref} from 'vue';
import {chatApi} from '../../services/chat';
import type {SessionUserMessageItemVO} from '../../types/chat';

const DEFAULT_PAGE_SIZE = 30;

/**
 * 单会话内用户消息历史的游标分页状态机。
 *
 * <p>后端按时间倒序（最新在前）游标分页返回；本状态机在内存里以时间升序（旧 → 新）维护，
 * 使展示列表天然与聊天流同方向（默认停在最底部，向上滚动时自动拉取更早一页前置插入）。</p>
 */
export function useSessionUserHistory(pageSize = DEFAULT_PAGE_SIZE) {
  /** 已加载的用户消息列表（时间升序：旧 → 新，末位为最新）。 */
  const items = ref<SessionUserMessageItemVO[]>([]);
  const total = ref(0);
  const hasMore = ref(false);
  const nextCursor = ref<string | null>(null);
  const loading = ref(false);
  const loadingMore = ref(false);
  const error = ref('');

  let loadedSessionId: string | null = null;
  let requestSeq = 0;
  let controller: AbortController | null = null;

  const abortInFlight = (): void => {
    if (controller) {
      controller.abort();
      controller = null;
    }
  };

  const reset = (): void => {
    requestSeq++;
    abortInFlight();
    loadedSessionId = null;
    items.value = [];
    total.value = 0;
    hasMore.value = false;
    nextCursor.value = null;
    loading.value = false;
    loadingMore.value = false;
    error.value = '';
  };

  /** 拉取目标会话的首屏（最新一页），并转为旧 → 新顺序。 */
  const loadInitial = async (sessionId: string): Promise<boolean> => {
    if (!sessionId) {
      reset();
      return false;
    }
    const seq = ++requestSeq;
    abortInFlight();
    const nextController = new AbortController();
    controller = nextController;
    const switchedSession = loadedSessionId !== sessionId;
    loadedSessionId = sessionId;
    if (switchedSession) {
      items.value = [];
      total.value = 0;
      hasMore.value = false;
      nextCursor.value = null;
    }
    loading.value = true;
    loadingMore.value = false;
    error.value = '';

    try {
      const res = await chatApi.fetchSessionUserMessages(sessionId, null, pageSize, nextController.signal);
      if (seq !== requestSeq) return false;
      if (!res.ok) {
        error.value = res.error;
        return false;
      }
      // 后端返回新 → 旧，翻转为旧 → 新以匹配列表默认落底交互。
      items.value = [...res.data.records].reverse();
      total.value = res.data.total;
      hasMore.value = res.data.hasMore;
      nextCursor.value = res.data.nextCursor;
      return true;
    } catch {
      if (nextController.signal.aborted || seq !== requestSeq) return false;
      return false;
    } finally {
      if (seq === requestSeq) {
        loading.value = false;
        if (controller === nextController) controller = null;
      }
    }
  };

  /** 向上滚动触顶时拉取更早一页并前置拼入，返回新增条数。 */
  const loadOlder = async (): Promise<number> => {
    if (!loadedSessionId || !hasMore.value || !nextCursor.value || loading.value || loadingMore.value) {
      return 0;
    }
    const sessionId = loadedSessionId;
    const cursor = nextCursor.value;
    const seq = ++requestSeq;
    abortInFlight();
    const nextController = new AbortController();
    controller = nextController;
    loadingMore.value = true;
    error.value = '';

    try {
      const res = await chatApi.fetchSessionUserMessages(sessionId, cursor, pageSize, nextController.signal);
      if (seq !== requestSeq || loadedSessionId !== sessionId) return 0;
      if (!res.ok) {
        error.value = res.error;
        return 0;
      }
      const existingIds = new Set(items.value.map(item => String(item.messageId)));
      const olderChronological = [...res.data.records]
        .reverse()
        .filter(item => !existingIds.has(String(item.messageId)));

      if (olderChronological.length > 0) {
        items.value = [...olderChronological, ...items.value];
      }
      total.value = res.data.total;
      hasMore.value = res.data.hasMore;
      nextCursor.value = res.data.nextCursor;
      return olderChronological.length;
    } catch {
      if (nextController.signal.aborted || seq !== requestSeq) return 0;
      return 0;
    } finally {
      if (seq === requestSeq) {
        loadingMore.value = false;
        if (controller === nextController) controller = null;
      }
    }
  };

  const dispose = (): void => {
    requestSeq++;
    abortInFlight();
  };

  return {
    items,
    total,
    hasMore,
    nextCursor,
    loading,
    loadingMore,
    error,
    loadInitial,
    loadOlder,
    reset,
    dispose,
  };
}
