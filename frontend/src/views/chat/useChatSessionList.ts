import {type ComputedRef, type Ref, ref} from 'vue';
import {useApplicationSessionStore} from '../../stores/applicationSessionStore';
import {chatApi} from '../../services/chat';
import type {ChatMessage, ChatSession} from '../../types/chat';
import {
    buildSessionMarkdown,
    isSessionActive,
    mergeSubSessionTree,
    mergeTurns,
    mergeTurnViews,
    synthesizeFailedTurnBubbles
} from '../../utils/session';
import {upsertTurnViewIntoMessages} from './blockProjection';
import {attachPromptCards} from '../../utils/toolCallCard';
import {mergeSessionListSnapshot} from '../../utils/sessionListMerge';
import {useConfirm} from '../../composables/useConfirm';
import {t} from '../../i18n';
import type {DraftSessionResult} from '../../composables/useDraftSession';

export interface ChatSessionListOptions {
  localSessions: Ref<ChatSession[]>;
  localActiveId: Ref<string | null>;
  currentActiveSession: ComputedRef<ChatSession | null | undefined>;
  displayedMessages: ComputedRef<ChatMessage[]>;
  localActiveWorkspaceId: Ref<string | number | null>;
  /** 切走会话前的清理钩子（断开在途请求等）；可返回 Promise —— 切进某条会话前要先等它（分屏草稿落盘）。 */
  beforeSwitchSession: (nextId: string) => void | Promise<void>;
  /** 「当前会话是否正在生成」判据：命中相同的会话时只滚到底，不重拉历史冲掉流。 */
  isGenerating: () => boolean;
  /** 强制滚到底：只在「已经在看这个会话、又要它落底」的场景用。 */
  scrollToBottomForce: () => void;
  /** 会话首次载入完成后的落点（复位跟随模式 + 落底）：主会话与侧栏同一份实现。 */
  scrollToInitialAnchor: () => void;
  /** 把会话树的上下文用量快照种进用量表。 */
  seedContextUsageFromTree: (rootId: string | number, tree: any) => void;
  /** 清空「上一条/最后一条消息 id」的滚动锚点。 */
  resetScrollAnchors: () => void;
  /** 新建会话时清空子会话查看态。 */
  onNewSession: () => void;
  /** 取（幂等建）某工作空间的草稿会话：新建会话与发送前的唯一建法。 */
  ensureDraftSession: (workspaceId?: string | number | null) => Promise<DraftSessionResult>;
  /** 用户主动切换工作空间（切工作区 + 切到该工作空间的草稿会话）。 */
  switchWorkspaceTo: (workspaceId: string | number | null) => Promise<DraftSessionResult>;
  /** 内部回填工作区 id：只同步显示，不建会话。 */
  syncWorkspaceId: (workspaceId: string | number | null) => void;
  /** 建会话请求是否在途（用于界面禁用，避免连点发多次请求）。 */
  creating: Readonly<Ref<boolean>>;
}

/**
 * 会话列表：选中、新建、删除、重命名、清空、导出。
 *
 * <p>会话数据由本模块自己持有并直接落库，变更即刻写回本地 ref。</p>
 */
export function useChatSessionList(options: ChatSessionListOptions) {
  const applicationSessions = useApplicationSessionStore();
  const {
    localSessions,
    localActiveId,
    currentActiveSession,
    displayedMessages,
    localActiveWorkspaceId,
    beforeSwitchSession,
    isGenerating,
    scrollToBottomForce,
    scrollToInitialAnchor,
    seedContextUsageFromTree,
    resetScrollAnchors,
    onNewSession,
    ensureDraftSession,
    switchWorkspaceTo,
    syncWorkspaceId,
    creating,
  } = options;

  const { confirm, notice, busy } = useConfirm();
  const isLoadingCurrentSession = ref(false);
  const sessionLoadError = ref('');

  const handleSelectSession = async (id: string, selectOptions?: { skipInitialScroll?: boolean }) => {
    // 关键保护：若点击的正是当前正在生成中的会话，绝不重新拉取后端历史以防冲掉正在流式更新的消息
    if (localActiveId.value === id && isGenerating()) {
      if (!selectOptions?.skipInitialScroll) {
        scrollToBottomForce();
      }
      return;
    }

    // 切走旧会话：断开它的在途请求（新会话的在途轮次另有自己的 controller）。
    if (localActiveId.value !== id) {
      await beforeSwitchSession(id);
    }

    resetScrollAnchors();
    localActiveId.value = id;
    // 切换会话立即同步本地已知的 workspaceId，避免详情请求在途期间顶部项目与侧栏工作区状态短暂分叉。
    const cachedWsId = localSessions.value.find(s => String(s.id) === String(id))?.workspaceId;
    if (cachedWsId !== undefined && cachedWsId !== null && String(cachedWsId).trim() !== '') {
      syncWorkspaceId(cachedWsId);
    }

    isLoadingCurrentSession.value = true;
    sessionLoadError.value = '';
    try {
      const detailRes = await chatApi.fetchSessionDetail(id);
      if (!detailRes.ok) {
        sessionLoadError.value = detailRes.error;
        return;
      }
      const detail = detailRes.data;
      const idx = localSessions.value.findIndex(s => s.id === id);
      if (idx !== -1) {
        const previous = localSessions.value[idx];
        // 详情请求在途期间，实时流可能已经往这个会话写进了正文（用户点进一个正在跑的会话时必然如此）。
        // 直接用 `...detail` 展开会把 messages 整体换成「请求发起那一刻的快照」，
        // 在途到达的正文随之消失（用户看到内容闪一下又没了）。
        // 因此以「上一份 messages」为底、把详情的每个轮次视图逐轮 upsert 进去：
        // 实时已写入的轮次不会被回退，详情只补齐缺失的轮次与过程数据。
        const mergedTurns = mergeTurns(previous.turns, detail.turns);
        const mergedViews = mergeTurnViews(previous.turnViews, detail.turnViews);
        const mergedMessages = previous.messages.slice();
        for (const view of Object.values(mergedViews)) {
          if (view) upsertTurnViewIntoMessages(mergedMessages, view);
        }
        attachPromptCards(mergedMessages, detail.messages.flatMap(message => message.promptCards ?? []));
        localSessions.value[idx] = {
          ...previous,
          ...detail,
          // 详情只带子会话元数据，不能冲掉在途期间加载的历史和实时内容。
          subSessions: mergeSubSessionTree(previous.subSessions, detail.subSessions ?? []),
          // ⚠️ 合成失败气泡必须在合并**之后**、用**合并后**的 turns：
          //    失败轮（模型接口 400 这类）在库里只有 USER 行，没有 assistant 行可合并，
          //    只能按 turns 判 FAILED 后补气泡，否则用户点进失败会话什么都看不到。
          messages: synthesizeFailedTurnBubbles(mergedMessages, mergedTurns),
          turns: mergedTurns,
          // 块视图跨页累计，避免丢掉已翻开页的内容。
          turnViews: mergedViews,
          hasMoreMessages: !!detail.hasMoreMessages,
          nextMessageCursor: detail.nextMessageCursor ?? null,
        };
      } else {
        // 首屏走这里（会话列表里第一次点开）：turns 来自 detail（可能缺省，合成器按空表处理）。
        localSessions.value.unshift({
          ...detail,
          messages: synthesizeFailedTurnBubbles(detail.messages, detail.turns ?? {}),
        });
      }

      seedContextUsageFromTree(detail.id, {
        root: detail,
        subSessions: detail.subSessions,
      });

      const currentWsId = detail.workspaceId || localSessions.value[idx]?.workspaceId;
      if (currentWsId) {
        // 只是把打开会话所属的工作区同步到下拉框，属于内部回填：不能建草稿会话。
        syncWorkspaceId(currentWsId);
      }
    } catch (err) {
      console.error('获取会话详情及消息列表失败:', err);
      sessionLoadError.value = t('chat.view.sessionLoadFailed');
    } finally {
      isLoadingCurrentSession.value = false;
      // 搜索定位打开会话时由导航器接管滚动落点，跳过默认吸底避免把视口拽回底部。
      if (!selectOptions?.skipInitialScroll) {
        // 载入完成即确立初始落点：从底部开始（游标分页先给最新一页）。
        scrollToInitialAnchor();
      }
    }
  };

  /** 重试加载当前会话详情（失败态可见后的重试入口） */
  const handleRetrySessionLoad = () => {
    const id = localActiveId.value;
    if (!id) return;
    sessionLoadError.value = '';
    void handleSelectSession(id);
  };

  /**
   * 新建会话 = 切到目标工作空间的草稿会话。
   *
   * <p>不再在本地拼一个临时会话：会话 id 必须从服务端建会话返回的 SessionVO 拿，
   * 否则「界面已切到新会话、后端还不知道它」会让首条消息落空。请求在途期间由
   * {@code creating} 拦住连点，失败只提示一句、不切页面。</p>
   */
  const handleNewSession = async (workspaceId?: string | number | null) => {
    if (creating.value) return;
    const target = workspaceId === undefined ? localActiveWorkspaceId.value : workspaceId;
    // 目标工作空间没变时只需取它的草稿会话；变了才算「切换」，免得界面闪一下切换态。
    const sameWorkspace = String(target ?? '') === String(localActiveWorkspaceId.value ?? '');
    const result = sameWorkspace ? await ensureDraftSession(target) : await switchWorkspaceTo(target);
    if (!result.ok) {
      void notice(result.message);
      return;
    }
    onNewSession();
  };

  /**
   * 按后端权威重拉会话列表（只补元数据，正文仍留在本地，见 {@link mergeSessionListSnapshot}）。
   *
   * <p>写操作失败后必须走一次：本地列表可能已经落后于库（比如会话在别处被清掉），
   * 不重拉就会拿着陈旧的行反复重试，而用户看到的永远是同一句失败。</p>
   *
   * <p>首条消息受理（草稿转正）后也要走一次：会话名与组内位置都是后端算的，
   * 前端不自己取名、不自己排序，只把权威结果搬回来。</p>
   */
  const reconcileSessionList = async () => {
    const snapshot = await chatApi.fetchSessions();
    if (snapshot.ok) {
      localSessions.value = mergeSessionListSnapshot(localSessions.value, snapshot.data);
    }
  };

  /**
   * 从这里分叉：以该轮次为界把历史复制成新的独立会话，成功后切过去。
   *
   * <p>新会话的 id 只认后端返回值（分叉是后端建实体），本地不造 id；
   * 列表也必须重拉 —— 名字、分组位置、分叉标识全在库里。</p>
   *
   * <p>整段写入是后端的事务脚本（几百行插入），必须给进行中提示。</p>
   *
   * @param turnId 以哪一轮为界分叉
   * @param fromSessionId 从哪条会话分叉；缺省＝主视图当前会话（分屏面板会显式传自己那条）
   */
  const handleBranchSession = async (turnId: string, fromSessionId?: string): Promise<void> => {
    const sessionId = fromSessionId ?? localActiveId.value;
    if (!sessionId) return;
    const closeBusy = busy({content: t('chat.branch.running')});
    let result: Awaited<ReturnType<typeof chatApi.branchSession>>;
    try {
      result = await chatApi.branchSession(sessionId, turnId);
    } finally {
      closeBusy();
    }
    if (!result.ok) {
      void notice(result.message);
      return;
    }
    await reconcileSessionList();
    await handleSelectSession(String(result.data.id));
  };

  /**
   * 会话在别处被删掉了（例如删除定时任务时连带删掉它派生的审计会话）：只收口本地状态，
   * 不再发删除请求 —— 服务端已经删完了。当前正在看的那条也要退出，
   * 否则界面会停在一个已经不存在、下一次发言必然报错的会话上。
   */
  const handleSessionsRemoved = (ids: string[]) => {
    if (ids.length === 0) return;
    const removed = new Set(ids);
    ids.forEach(id => applicationSessions.forget(id));
    localSessions.value = localSessions.value.filter(s => !removed.has(s.id));
    if (localActiveId.value && removed.has(localActiveId.value)) localActiveId.value = null;
  };

  const handleDeleteSession = async (id: string) => {
    const session = localSessions.value.find(s => s.id === id);
    // 硬性门槛：会话处于活跃状态时禁止删除
    if (isSessionActive(session, {
      isGenerating: isGenerating(),
      activeSessionId: localActiveId.value,
      applicationStates: applicationSessions.states
    })) {
      void notice(t('chat.sidebar.deleteSessionActiveBlocked'));
      return;
    }

    const ok = await confirm({
      title: t('chat.sidebar.deleteSession'),
      content: t('chat.sidebar.deleteSessionConfirm', {
        name: session?.title || t('session.newConversation')
      }),
      type: 'danger',
      confirmText: t('common.remove')
    });
    if (!ok) return;

    // 整棵树按「一个会话一个短事务」删，耗时随子会话数增长：必须给出进行中提示，
    // 否则用户面对的是一个看起来卡死的界面。
    const closeBusy = busy({content: t('chat.view.deletingSession')});
    let result: Awaited<ReturnType<typeof chatApi.deleteSession>>;
    try {
      result = await chatApi.deleteSession(id);
    } finally {
      closeBusy();
    }
    if (result.ok) {
      handleSessionsRemoved([id]);
      return;
    }
    // 失败原因由后端/分类给出，不再统一糊成一句「请重试」
    void notice(result.message);
    await reconcileSessionList();
  };

  /**
   * 批量删除（侧栏「批量操作」的落点）。
   *
   * <p><b>与单条删除共用一套口径</b>：后端逐棵树删，前端只负责收口。部分成功是正常结果 ——
   * 选中集合里可能有正在执行的会话被闸门拒绝，那几条必须留在列表里。</p>
   *
   * <p>成功的先本地收口（服务端已删，界面立刻响应），失败的靠一次对账恢复：
   * 与其在这里推演哪几条被拒、拒完还该不该显示，不如让列表以服务端事实为准。</p>
   */
  const handleDeleteSessions = async (ids: string[]) => {
    if (ids.length === 0) return;
    // 批量是逐棵树删的，耗时随条数线性增长：必须给进行中提示，
    // 否则用户面对的是一个看起来卡死的界面（与单条删除同理）。
    const closeBusy = busy({ content: t('chat.view.deletingSessions', { count: ids.length }) });
    let result: Awaited<ReturnType<typeof chatApi.batchDeleteSessions>>;
    try {
      result = await chatApi.batchDeleteSessions(ids);
    } finally {
      closeBusy();
    }
    if (!result.ok) {
      void notice(result.message);
      await reconcileSessionList();
      return;
    }
    const failed = new Set(result.failedIds);
    handleSessionsRemoved(ids.filter(id => !failed.has(id)));
    if (failed.size > 0) {
      void notice(t('chat.sidebar.batchDeletePartial', { count: failed.size }));
      await reconcileSessionList();
    }
  };

  /**
   * 系统自动改名的落地：只改本地那一条的标题。
   *
   * <p>名字的权威仍在库里 —— 这里不排序、不重拉，位置由后端 {@code update_time} 决定，
   * 下一次列表对齐自然会跟上。</p>
   */
  const applySessionRenamed = (id: string, name: string) => {
    const idx = localSessions.value.findIndex(s => s.id === id);
    if (idx !== -1) localSessions.value[idx] = {...localSessions.value[idx], title: name};
  };

  const handleRenameSession = async (id: string, name: string) => {
    const trimmed = name.trim();
    if (!trimmed) return;
    const ok = await chatApi.renameSession(id, trimmed);
    if (ok) applySessionRenamed(id, trimmed);
  };

  /**
   * 置顶 / 取消置顶。
   *
   * <p>接口成功后**只认后端状态**：先落下 `isPinned`，再拉一次列表按后端顺序重排。
   * 本地不写比较器 —— 排序规则只有后端 `ORDER BY` 一处。</p>
   */
  const handleTogglePin = async (id: string) => {
    const session = localSessions.value.find(item => item.id === id);
    if (!session) return;
    const target = !session.isPinned;

    if (!await chatApi.toggleSessionPin(id, target)) {
      void notice(t('chat.sidebar.pinFailed'));
      return;
    }
    session.isPinned = target;

    await reconcileSessionList();
  };

  // 清空历史对话：调用后端整库清空接口，避免仅删当前页 100 条或并发删除抢锁失败
  const handleClearSessions = async () => {
    const ids = localSessions.value.map(s => s.id);
    // 整库清空是重活（14 张表 + 4 个目录），必须给进行中提示，不能让它看起来像卡死
    const closeBusy = busy({content: t('chat.view.clearingSessions')});
    let result: Awaited<ReturnType<typeof chatApi.clearSessions>>;
    try {
      result = await chatApi.clearSessions();
    } finally {
      closeBusy();
    }
    if (result.ok) {
      ids.forEach(id => applicationSessions.forget(id));
      localSessions.value = [];
      localActiveId.value = null;
      void notice(t('chat.view.clearedAll', { count: result.count > 0 ? result.count : ids.length }));
      return;
    }
    void notice(result.message);
    await reconcileSessionList();
  };

  // 快捷指令「清空当前会话」——**已禁用**（语义未定，见历史设计说明）。
  const handleClearCurrentSession = () => {
    console.warn('[chat] 「清空当前会话」暂未开放。');
  };

  // 快捷指令导出当前会话为 Markdown
  const handleExportSession = () => {
    const session = currentActiveSession.value;
    const exported = displayedMessages.value;
    if (!session || exported.length === 0) {
      void notice(t('chat.view.nothingToExport'));
      return;
    }
    const blob = new Blob([buildSessionMarkdown(session.title, exported)], { type: 'text/markdown;charset=utf-8' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `${session.title || 'chat-export'}-${Date.now()}.md`;
    a.click();
    URL.revokeObjectURL(url);
  };

  return {
    isLoadingCurrentSession,
    sessionLoadError,
    handleSelectSession,
    handleRetrySessionLoad,
    handleNewSession,
    handleDeleteSession,
    handleDeleteSessions,
    handleSessionsRemoved,
    handleRenameSession,
    applySessionRenamed,
    handleBranchSession,
    handleTogglePin,
    handleClearSessions,
    handleClearCurrentSession,
    handleExportSession,
    reconcileSessionList,
  };
}
