import {computed, type ComputedRef, ref} from 'vue';
import {chatApi} from '../../services/chat';
import type {ChatMessage, ChatSession, SubSessionVO} from '../../types/chat';
import {resolveRootSessionId} from '../../utils/session';
import {isWorkflowNodeSubSession} from '../../utils/sessionVisibility';
import {absorbSubSessionHistory} from './subSessionHistory';
import {toSubItemStatus} from '../../utils/subSessionStatus';
import type {SubSessionItem} from '../../components/chat/SubAgentSidePanel.vue';
import {t} from '../../i18n';

export interface ChatSubSessionOptions {
  currentActiveSession: ComputedRef<ChatSession | null | undefined>;
}

/**
 * 子会话面板：右侧子代理轨迹列表、详情切换与分页加载。
 *
 * <p>数据来源是会话实体声明的 {@code subSessions}（由会话树接口写入）。</p>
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

  /** 详情抽屉的目标子会话：每次按 id 从当前会话树解析，永远指向最新 VO。 */
  const selectedSubSessionForDetail = computed<SubSessionVO | null>(() => {
    const id = selectedSubSessionDetailId.value;
    if (id === null) return null;
    const found = currentActiveSession.value?.subSessions?.find(sub => sub?.id != null && String(sub.id) === id);
    return found ?? null;
  });
  const isSubSessionDetailOpen = ref(false);
  const activeViewingSubSessionId = ref<string | number | null>(null);

  const isLoadingSubMessages = ref(false);
  const subMessagesError = ref('');
  const subSessionPaginationMap = ref<Record<string, {
    hasMore: boolean;
    nextCursor: string | null;
    messages: ChatMessage[];
    historyRevision: string | undefined;
  }>>({});
  const isLoadingMoreSubMessages = ref(false);
  const subHistoryLoadError = ref('');
  let messagesRequestVersion = 0;
  let moreRequestVersion = 0;

  /** 完整子会话视图集合（含工作流节点，供画布「过程 →」直达打开后加载历史与流式轨迹）。 */
  const allSubSessionItems = computed<SubSessionItem[]>(() => {
    const session = currentActiveSession.value;
    const rootId = resolveRootSessionId(session);
    if (!rootId) return [];

    const map = new Map<string, SubSessionItem>();
    for (const vo of session?.subSessions ?? []) {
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

  /** 团队委派子代理列表（排除工作流节点子会话，用于底部团队胶囊与成员列表收敛展示）。 */
  const availableSubSessionItems = computed<SubSessionItem[]>(() =>
    allSubSessionItems.value.filter(item => !isWorkflowNodeSubSession(item.subSession))
  );

  /** 当前正在查看的子会话详情（支持从团队列表或工作流画布直达节点）。 */
  const activeViewingSubSession = computed(() => {
    if (activeViewingSubSessionId.value === null) return null;
    return allSubSessionItems.value.find(it => String(it.id) === String(activeViewingSubSessionId.value)) || null;
  });

  /** 传给侧边轨迹面板的项目集：默认仅显示委派子代理，打开工作流节点轨迹时临时拼入该当前节点。 */
  const sidePanelSubSessionItems = computed<SubSessionItem[]>(() => {
    const active = activeViewingSubSession.value;
    if (!active || !isWorkflowNodeSubSession(active.subSession)) {
      return availableSubSessionItems.value;
    }
    return [...availableSubSessionItems.value, active];
  });

  const hasMoreSubMessages = computed(() => {
    if (activeViewingSubSessionId.value === null) return false;
    return !!subSessionPaginationMap.value[String(activeViewingSubSessionId.value)]?.hasMore;
  });

  /** 子会话消息列表（右侧子会话面板）。 */
  const activeSubSessionMessages = computed<ChatMessage[]>(() => {
    if (activeViewingSubSessionId.value === null) return [];
    const sub = allSubSessionItems.value.find(it => String(it.id) === String(activeViewingSubSessionId.value));
    return sub?.subSession?.messages ?? [];
  });

  /** 当前选中的子会话完整 VO 对象 */
  const activeViewingSubSessionVO = computed<SubSessionVO | null>(() => {
    if (activeViewingSubSessionId.value === null) return null;
    const key = String(activeViewingSubSessionId.value);
    const found = allSubSessionItems.value.find(it => String(it.id) === key);
    if (found?.subSession) return found.subSession;
    if (currentActiveSession.value?.subSessions) {
      const fromTree = currentActiveSession.value.subSessions.find(s => String(s.id) === key);
      if (fromTree) return fromTree;
    }
    return null;
  });

  const handleOpenSubSessionDetailFromOverview = (sub: SubSessionVO) => {
    if (sub?.id == null) return;
    selectedSubSessionDetailId.value = String(sub.id);
    isSubSessionDetailOpen.value = true;
  };

  /**
   * 补齐指定子会话的历史（选中、终态回查、重连对账共用）。
   *
   * <p><b>只搬数据，不动面板开合</b>：内部刷新也走这条链路，若在这里展开面板，
   * 子会话一进终态右侧栏就会自己弹出来。</p>
   */
  const loadSubSessionMessages = async (subId: string | number | null, refresh = false) => {
    const requestVersion = ++messagesRequestVersion;
    moreRequestVersion += 1;
    isLoadingSubMessages.value = false;
    isLoadingMoreSubMessages.value = false;
    subMessagesError.value = '';
    subHistoryLoadError.value = '';
    activeViewingSubSessionId.value = subId;
    if (subId === null) return;
    const key = String(subId);

    const ownerId = currentActiveSession.value?.id;
    const historyRevision = currentActiveSession.value?.historyRevision;
    const loaded = subSessionPaginationMap.value[key];
    const current = allSubSessionItems.value.find(it => String(it.id) === key);
    const hasMessages = (current?.subSession?.messages?.length ?? 0) > 0;
    // 缓存必须属于当前消息数组与历史版本，几条新到的实时消息不能复活旧加载标记。
    if (!refresh && loaded && hasMessages && loaded.messages === current?.subSession?.messages
      && loaded.historyRevision === historyRevision) return;

    const isCurrentRequest = () => requestVersion === messagesRequestVersion
      && currentActiveSession.value?.id === ownerId
      && currentActiveSession.value?.historyRevision === historyRevision;

    // 后台补齐时继续展示已有轨迹，避免每次终态回查都闪回整屏加载态。
    isLoadingSubMessages.value = !refresh || !hasMessages;
    try {
      const res = await chatApi.fetchSessionMessages(subId, null, 50);
      if (!isCurrentRequest()) return;
      if (!res.ok) {
        delete subSessionPaginationMap.value[key];
        subMessagesError.value = res.error;
        return;
      }
      const sub = allSubSessionItems.value.find(it => String(it.id) === key);
      // 与详情抽屉共用同一吸入逻辑：写进 VO 上的实时数组，实时事件与历史不会各存一份。
      const messages = absorbSubSessionHistory(sub?.subSession, res.data);
      if (messages) {
        subSessionPaginationMap.value[key] = {
          hasMore: res.data.hasMore, nextCursor: res.data.nextCursor, messages, historyRevision,
        };
      }
    } catch (err) {
      if (!isCurrentRequest()) return;
      delete subSessionPaginationMap.value[key];
      console.error('加载子会话消息失败:', err);
      subMessagesError.value = t('chat.view.subMessagesLoadFailed');
    } finally {
      if (requestVersion === messagesRequestVersion) isLoadingSubMessages.value = false;
    }
  };

  /**
   * 用户点选子会话（消息区卡片、侧栏二级分支、任务栏团队胶囊）。
   *
   * <p>选中即展开右侧面板：这些入口点击时面板通常是收起的，不展开就等于「点了没反应」。
   * 展开是用户意图，所以只长在这里 —— 内部刷新走 {@link loadSubSessionMessages}。</p>
   */
  const handleSelectSubSessionOption = async (subId: string | number | null, refresh = false) => {
    if (subId !== null) {
      isSubPanelOpen.value = true;
    } else if (availableSubSessionItems.value.length === 0) {
      isSubPanelOpen.value = false;
    }
    await loadSubSessionMessages(subId, refresh);
  };

  const handleLoadMoreSubSessionHistory = async () => {
    const subId = activeViewingSubSessionId.value;
    if (subId === null || isLoadingMoreSubMessages.value) return;
    const key = String(subId);
    const page = subSessionPaginationMap.value[key];
    if (!page?.hasMore || !page.nextCursor) return;
    const ownerId = currentActiveSession.value?.id;
    const historyRevision = currentActiveSession.value?.historyRevision;
    if (page.messages !== activeViewingSubSessionVO.value?.messages || page.historyRevision !== historyRevision) {
      await loadSubSessionMessages(subId, true);
      return;
    }
    const requestVersion = ++moreRequestVersion;
    const isCurrentRequest = () => requestVersion === moreRequestVersion
      && currentActiveSession.value?.id === ownerId
      && currentActiveSession.value?.historyRevision === historyRevision;

    isLoadingMoreSubMessages.value = true;
    subHistoryLoadError.value = '';
    try {
      const res = await chatApi.fetchSessionMessages(subId, page.nextCursor, 50);
      if (!isCurrentRequest()) return;
      if (!res.ok) {
        subHistoryLoadError.value = res.error;
        return;
      }
      const sub = allSubSessionItems.value.find(it => String(it.id) === key);
      // 同一吸入逻辑：更早页的摘要可能正好包含某个失败轮，顺序由该函数内部保证。
      const messages = absorbSubSessionHistory(sub?.subSession, res.data);
      if (messages) {
        subSessionPaginationMap.value[key] = {
          hasMore: res.data.hasMore, nextCursor: res.data.nextCursor, messages, historyRevision,
        };
      }
    } catch (err) {
      if (!isCurrentRequest()) return;
      console.error('加载更多子会话消息失败:', err);
      subHistoryLoadError.value = t('chat.view.historyLoadFailed');
    } finally {
      if (requestVersion === moreRequestVersion) isLoadingMoreSubMessages.value = false;
    }
  };

  const handleRetrySubSessionMessages = () => {
    const subId = activeViewingSubSessionId.value;
    if (subId === null) return;
    subMessagesError.value = '';
    void loadSubSessionMessages(subId, true);
  };

  /** 重连和终态回查必须绕过点击缓存，否则断线期间的历史缺口会一直留着。 */
  const refreshViewedSubSessionHistory = async (ownerSessionId: string) => {
    if (String(currentActiveSession.value?.id) !== ownerSessionId) return;
    const subId = activeViewingSubSessionId.value;
    if (subId !== null) await loadSubSessionMessages(subId, true);
  };

  /**
   * 子会话进入终态（完成 / 失败 / 取消）后的定点刷新。
   *
   * <p><b>为什么要作废分页缓存</b>：缓存命中的判据是「消息数组与历史版本没变」，
   * 而轮次摘要（`turns`）不算在里面 —— 子会话跑完时消息数组可能一字未变，
   * 于是下次点开命中缓存、继续拿运行中的轮次状态渲染组尾工具条：外层写着「完成」，
   * 里面还写着「执行中」。</p>
   *
   * <p>正在查看的那一个立即回查权威历史（不等下次点击）；其余只作废缓存，
   * 避免终态瞬间为所有子会话各发一次请求。</p>
   *
   * <p>回查走 {@link loadSubSessionMessages}：终态是后台事件，不是用户点选，
   * 不能借道选中入口把右侧面板展开（否则每轮结束面板都会自己弹出来）。</p>
   */
  const handleSubSessionTerminated = async (subId: string) => {
    const key = String(subId);
    delete subSessionPaginationMap.value[key];
    if (String(activeViewingSubSessionId.value) !== key) return;
    await loadSubSessionMessages(subId, true);
  };

  /** 切走会话时重置子会话查看态。 */
  const resetSubSessionView = () => {
    messagesRequestVersion += 1;
    moreRequestVersion += 1;
    subSessionPaginationMap.value = {};
    isLoadingSubMessages.value = false;
    isLoadingMoreSubMessages.value = false;
    subMessagesError.value = '';
    subHistoryLoadError.value = '';
    activeViewingSubSessionId.value = null;
    selectedSubSessionDetailId.value = null;
    isSubSessionDetailOpen.value = false;
  };

  return {
    isSubPanelOpen,
    isSubSessionsOverviewOpen,
    selectedSubSessionForDetail,
    isSubSessionDetailOpen,
    activeViewingSubSessionId,
    isLoadingSubMessages,
    subMessagesError,
    isLoadingMoreSubMessages,
    subHistoryLoadError,
    hasMoreSubMessages,
    availableSubSessionItems,
    sidePanelSubSessionItems,
    activeViewingSubSession,
    activeSubSessionMessages,
    activeViewingSubSessionVO,
    resolveRootSessionId,
    handleOpenSubSessionDetailFromOverview,
    handleSelectSubSessionOption,
    handleLoadMoreSubSessionHistory,
    handleRetrySubSessionMessages,
    refreshViewedSubSessionHistory,
    handleSubSessionTerminated,
    resetSubSessionView,
  };
}
