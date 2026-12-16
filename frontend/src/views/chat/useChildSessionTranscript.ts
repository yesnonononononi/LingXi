import {computed, type ComputedRef, ref, type Ref} from 'vue';
import {chatApi} from '../../services/chat';
import type {ChatMessage, ChatSession, ChatTurn, SubSessionVO} from '../../types/chat';
import {buildMessageTurnMap, mergeSubSessionTree, resolveRootSessionId} from '../../utils/session';
import {findChildSessionById} from '../../utils/sessionVisibility';
import {absorbSubSessionHistory} from './subSessionHistory';
import {t} from '../../i18n';

export interface UseChildSessionTranscriptOptions {
  /** 当前根会话（提供 ownerId、historyRevision 与子会话树真源） */
  currentActiveSession: ComputedRef<ChatSession | null | undefined>;
  /** 当前正在查看的子会话标识；变化不触发展开/收起外层面板，仅负责拉取与对齐数据 */
  viewingSubSessionId: Ref<string | number | null>;
  /**
   * 当目标 subId 尚未出现在当前会话的 subSessions 中时，是否自动拉一次会话树并合并回根会话
   *（工作流节点刚建立时可能先有运行快照后到树同步，需要开启为 true）。
   */
  ensureTreeOnMissing?: boolean;
}

export interface ChildSessionTranscriptState {
  viewingSubSession: ComputedRef<SubSessionVO | null>;
  messages: ComputedRef<ChatMessage[]>;
  turnMap: ComputedRef<Map<ChatMessage, { turn: ChatTurn | null; isGroupTail: boolean }>>;
  isLoading: Ref<boolean>;
  loadError: Ref<string>;
  hasMore: ComputedRef<boolean>;
  isLoadingMore: Ref<boolean>;
  loadMoreError: Ref<string>;
  load: (subId: string | number | null, refresh?: boolean) => Promise<void>;
  loadMore: () => Promise<void>;
  retry: () => void;
  refreshIfActive: (ownerSessionId: string) => Promise<void>;
  handleTerminated: (subId: string) => Promise<void>;
  reset: () => void;
}

/**
 * 公共子会话轨迹引擎（按 {@code subSessionId} 驱动）：
 * 团队委派侧栏与工作流节点检查器平级共用同一套拉取、分页、缓存与终态对账逻辑。
 *
 * <p><b>只搬数据，不动任何面板开合</b>：两条业务线的展示形态各自独立，
 * 这里把历史并入 {@code root.subSessions} 中对应 VO 的 {@code messages} 数组，
 * 让 SSE 实时帧与分页历史永远写在同一份数组上。</p>
 */
export function useChildSessionTranscript(
  options: UseChildSessionTranscriptOptions,
): ChildSessionTranscriptState {
  const { currentActiveSession, viewingSubSessionId, ensureTreeOnMissing = false } = options;

  const isLoading = ref(false);
  const loadError = ref('');
  const isLoadingMore = ref(false);
  const loadMoreError = ref('');
  const paginationMap = ref<Record<string, {
    hasMore: boolean;
    nextCursor: string | null;
    messages: ChatMessage[];
    historyRevision: string | undefined;
  }>>({});

  let messagesRequestVersion = 0;
  let moreRequestVersion = 0;

  const viewingSubSession = computed<SubSessionVO | null>(() =>
    findChildSessionById(currentActiveSession.value?.subSessions, viewingSubSessionId.value),
  );

  const messages = computed<ChatMessage[]>(() => viewingSubSession.value?.messages ?? []);

  const turnMap = computed(() =>
    buildMessageTurnMap(messages.value, viewingSubSession.value?.turns),
  );

  const hasMore = computed(() => {
    if (viewingSubSessionId.value === null) return false;
    return !!paginationMap.value[String(viewingSubSessionId.value)]?.hasMore;
  });

  const load = async (subId: string | number | null, refresh = false): Promise<void> => {
    const requestVersion = ++messagesRequestVersion;
    moreRequestVersion += 1;
    isLoading.value = false;
    isLoadingMore.value = false;
    loadError.value = '';
    loadMoreError.value = '';
    viewingSubSessionId.value = subId;
    if (subId === null) return;
    const key = String(subId);

    const ownerSession = currentActiveSession.value;
    const ownerId = ownerSession?.id;
    const rootId = ownerSession ? resolveRootSessionId(ownerSession) : null;
    const historyRevision = ownerSession?.historyRevision;
    const isCurrentRequest = () => requestVersion === messagesRequestVersion
      && currentActiveSession.value?.id === ownerId
      && currentActiveSession.value?.historyRevision === historyRevision;

    let current = findChildSessionById(ownerSession?.subSessions, key);
    const loaded = paginationMap.value[key];
    const hasMessages = (current?.messages?.length ?? 0) > 0;
    if (
      !refresh
      && loaded
      && hasMessages
      && loaded.messages === current?.messages
      && loaded.historyRevision === historyRevision
    ) {
      return;
    }

    isLoading.value = !refresh || !hasMessages;
    try {
      if (ensureTreeOnMissing && !current && rootId) {
        try {
          const treeRes = await chatApi.fetchSessionTree(rootId);
          if (!isCurrentRequest()) return;
          if (treeRes.ok && currentActiveSession.value) {
            currentActiveSession.value.subSessions = mergeSubSessionTree(
              currentActiveSession.value.subSessions,
              treeRes.data.subSessions ?? [],
            );
            current = findChildSessionById(currentActiveSession.value.subSessions, key);
          }
        } catch (treeErr) {
          console.warn('[useChildSessionTranscript] 补齐子会话树失败:', treeErr);
        }
      }

      const res = await chatApi.fetchSessionMessages(subId, null, 50);
      if (!isCurrentRequest()) return;
      if (!res.ok) {
        delete paginationMap.value[key];
        loadError.value = res.error;
        return;
      }
      const targetSub = findChildSessionById(currentActiveSession.value?.subSessions, key);
      const absorbed = absorbSubSessionHistory(targetSub, res.data);
      if (absorbed) {
        paginationMap.value[key] = {
          hasMore: res.data.hasMore,
          nextCursor: res.data.nextCursor,
          messages: absorbed,
          historyRevision,
        };
      }
    } catch (err) {
      if (!isCurrentRequest()) return;
      delete paginationMap.value[key];
      console.error('加载子会话消息失败:', err);
      loadError.value = t('chat.view.subMessagesLoadFailed');
    } finally {
      if (requestVersion === messagesRequestVersion) {
        isLoading.value = false;
      }
    }
  };

  const loadMore = async (): Promise<void> => {
    const subId = viewingSubSessionId.value;
    if (subId === null || isLoadingMore.value) return;
    const key = String(subId);
    const page = paginationMap.value[key];
    if (!page?.hasMore || !page.nextCursor) return;
    const ownerId = currentActiveSession.value?.id;
    const historyRevision = currentActiveSession.value?.historyRevision;
    if (page.messages !== viewingSubSession.value?.messages || page.historyRevision !== historyRevision) {
      await load(subId, true);
      return;
    }
    const requestVersion = ++moreRequestVersion;
    const isCurrentRequest = () => requestVersion === moreRequestVersion
      && currentActiveSession.value?.id === ownerId
      && currentActiveSession.value?.historyRevision === historyRevision;

    isLoadingMore.value = true;
    loadMoreError.value = '';
    try {
      const res = await chatApi.fetchSessionMessages(subId, page.nextCursor, 50);
      if (!isCurrentRequest()) return;
      if (!res.ok) {
        loadMoreError.value = res.error;
        return;
      }
      const targetSub = findChildSessionById(currentActiveSession.value?.subSessions, key);
      const absorbed = absorbSubSessionHistory(targetSub, res.data);
      if (absorbed) {
        paginationMap.value[key] = {
          hasMore: res.data.hasMore,
          nextCursor: res.data.nextCursor,
          messages: absorbed,
          historyRevision,
        };
      }
    } catch (err) {
      if (!isCurrentRequest()) return;
      console.error('加载更多子会话消息失败:', err);
      loadMoreError.value = t('chat.view.historyLoadFailed');
    } finally {
      if (requestVersion === moreRequestVersion) {
        isLoadingMore.value = false;
      }
    }
  };

  const retry = (): void => {
    const subId = viewingSubSessionId.value;
    if (subId === null) return;
    loadError.value = '';
    void load(subId, true);
  };

  const refreshIfActive = async (ownerSessionId: string): Promise<void> => {
    if (String(currentActiveSession.value?.id) !== ownerSessionId) return;
    const subId = viewingSubSessionId.value;
    if (subId !== null) await load(subId, true);
  };

  const handleTerminated = async (subId: string): Promise<void> => {
    const key = String(subId);
    delete paginationMap.value[key];
    if (String(viewingSubSessionId.value) !== key) return;
    await load(subId, true);
  };

  const reset = (): void => {
    messagesRequestVersion += 1;
    moreRequestVersion += 1;
    paginationMap.value = {};
    isLoading.value = false;
    isLoadingMore.value = false;
    loadError.value = '';
    loadMoreError.value = '';
    viewingSubSessionId.value = null;
  };

  return {
    viewingSubSession,
    messages,
    turnMap,
    isLoading,
    loadError,
    hasMore,
    isLoadingMore,
    loadMoreError,
    load,
    loadMore,
    retry,
    refreshIfActive,
    handleTerminated,
    reset,
  };
}
