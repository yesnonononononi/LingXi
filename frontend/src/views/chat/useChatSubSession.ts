import {computed, type ComputedRef, ref} from 'vue';
import type {ChatSession, SubSessionVO} from '../../types/chat';
import {resolveRootSessionId} from '../../utils/session';
import {findChildSessionById, partitionSubSessions} from '../../utils/sessionVisibility';
import {toSubItemStatus} from '../../utils/subSessionStatus';
import type {SubSessionItem} from '../../components/chat/SubAgentSidePanel.vue';
import {t} from '../../i18n';
import {useChildSessionTranscript} from './useChildSessionTranscript';

export interface ChatSubSessionOptions {
  currentActiveSession: ComputedRef<ChatSession | null | undefined>;
}

/**
 * 团队委派子会话面板：右侧子代理成员概览、详情抽屉与轨迹切换。
 *
 * <p>只消费团队委派产生的子会话（工作流节点已由 {@link partitionSubSessions} 分流，
 * 在画布内联检查器独立消费），消息加载与分页统一委托给 {@link useChildSessionTranscript}。</p>
 */
export function useChatSubSession(options: ChatSubSessionOptions) {
  const { currentActiveSession } = options;

  const isSubPanelOpen = ref(false);
  const isSubSessionsOverviewOpen = ref(false);
  /**
   * 详情抽屉的目标 id。
   *
   * <p>只存 id 不存 VO 对象：对账会整体替换 {@code subSessions}（见
   * {@code mergeSubSessionTree}），抓住旧对象等于抓住一份不会再更新的快照 ——
   * 抽屉里的消息与运行状态会停在打开那一刻。</p>
   */
  const selectedSubSessionDetailId = ref<string | null>(null);
  const isSubSessionDetailOpen = ref(false);
  const activeViewingSubSessionId = ref<string | number | null>(null);

  const transcript = useChildSessionTranscript({
    source: {
      // 团队委派线：子会话树与前文历史都在当前根会话上，找不到元数据时不自动补树。
      ownerId: computed(() => currentActiveSession.value?.id != null ? String(currentActiveSession.value.id) : null),
      revisionKey: computed(() => currentActiveSession.value?.historyRevision),
      findSubSession: subId => findChildSessionById(currentActiveSession.value?.subSessions, subId),
    },
    viewingSubSessionId: activeViewingSubSessionId,
  });

  const teamSubSessions = computed<SubSessionVO[]>(() =>
    partitionSubSessions(currentActiveSession.value?.subSessions).teamSubSessions,
  );

  /** 详情抽屉的目标子会话：每次按 id 从当前团队子会话解析，永远指向最新 VO。 */
  const selectedSubSessionForDetail = computed<SubSessionVO | null>(() =>
    findChildSessionById(teamSubSessions.value, selectedSubSessionDetailId.value),
  );

  /** 团队委派子代理视图列表（排除工作流节点，用于底部团队胶囊、成员概览与侧栏面板）。 */
  const availableSubSessionItems = computed<SubSessionItem[]>(() => {
    const session = currentActiveSession.value;
    const rootId = resolveRootSessionId(session);
    if (!rootId) return [];

    const map = new Map<string, SubSessionItem>();
    for (const vo of teamSubSessions.value) {
      if (vo?.id == null) continue;
      const id = String(vo.id);
      if (id === rootId) continue;
      map.set(id, {
        id: vo.id,
        agentId: vo.agentId,
        agentName: vo.name || (vo.agentId ? `Agent #${vo.agentId}` : t('chat.subSessions.fallbackName')),
        task: vo.name || '',
        status: toSubItemStatus(vo.runStatus, vo.lastOutcome),
        subSession: vo,
        tc: undefined,
      });
    }
    return Array.from(map.values());
  });

  /** 当前正在查看的团队子代理详情。 */
  const activeViewingSubSession = computed(() => {
    if (activeViewingSubSessionId.value === null) return null;
    return availableSubSessionItems.value.find(
      it => String(it.id) === String(activeViewingSubSessionId.value),
    ) || null;
  });

  /** 当前选中的团队子会话完整 VO 对象（非工作流节点）。 */
  const activeViewingSubSessionVO = computed<SubSessionVO | null>(() => {
    const found = activeViewingSubSession.value?.subSession;
    if (found) return found;
    return findChildSessionById(teamSubSessions.value, activeViewingSubSessionId.value);
  });

  const handleOpenSubSessionDetailFromOverview = (sub: SubSessionVO) => {
    if (sub?.id == null) return;
    selectedSubSessionDetailId.value = String(sub.id);
    isSubSessionDetailOpen.value = true;
  };

  /**
   * 用户点选团队子会话（消息区卡片、侧栏二级分支、任务栏团队胶囊）。
   *
   * <p>选中即展开右侧面板：这些入口点击时面板通常是收起的，不展开就等于「点了没反应」。</p>
   */
  const handleSelectSubSessionOption = async (subId: string | number | null, refresh = false) => {
    if (subId !== null) {
      isSubPanelOpen.value = true;
    } else if (availableSubSessionItems.value.length === 0) {
      isSubPanelOpen.value = false;
    }
    await transcript.load(subId, refresh);
  };

  /** 切走会话时重置子会话查看态。 */
  const resetSubSessionView = () => {
    transcript.reset();
    selectedSubSessionDetailId.value = null;
    isSubSessionDetailOpen.value = false;
  };

  return {
    isSubPanelOpen,
    isSubSessionsOverviewOpen,
    selectedSubSessionForDetail,
    isSubSessionDetailOpen,
    activeViewingSubSessionId,
    isLoadingSubMessages: transcript.isLoading,
    subMessagesError: transcript.loadError,
    isLoadingMoreSubMessages: transcript.isLoadingMore,
    subHistoryLoadError: transcript.loadMoreError,
    hasMoreSubMessages: transcript.hasMore,
    availableSubSessionItems,
    activeViewingSubSession,
    activeSubSessionMessages: transcript.messages,
    activeSubSessionTurnMap: transcript.turnMap,
    activeViewingSubSessionVO,
    resolveRootSessionId,
    handleOpenSubSessionDetailFromOverview,
    handleSelectSubSessionOption,
    handleLoadMoreSubSessionHistory: transcript.loadMore,
    handleRetrySubSessionMessages: transcript.retry,
    refreshViewedSubSessionHistory: transcript.refreshIfActive,
    handleSubSessionTerminated: transcript.handleTerminated,
    resetSubSessionView,
  };
}
