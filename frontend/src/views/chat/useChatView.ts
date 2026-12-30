import {computed, onBeforeUnmount, ref, type Ref, watch} from 'vue';
import {useApplicationSessionState} from './useApplicationSessionState';
import {GoalAPI, type SessionGoalVO} from '../../services/goal';
import type {
    AgentPermissionMode,
    ChatSession,
    ModelConfig,
    SessionVO,
    WorkspaceVO
} from '../../types/chat';
import {cloneInputSchemas, type ChatInputSchema} from '../../types/chatInputSchema';
import {isSessionRunning, resolveRootSessionId} from '../../utils/session';
import {usePendingChatQueue} from './usePendingChatQueue';
import {useChatOutcomeNotifications} from './useChatOutcomeNotifications';
import {createBrowserAgentHudBridge} from './browserAgentHud';
import {useSubSessionTaskProgress} from './useSubSessionTaskProgress';
import {useContextFacts} from '../../composables/useContextFacts';
import {useChatSessionList} from './useChatSessionList';
import {useChatWorkspace} from './useChatWorkspace';
import {useChatSubSession} from './useChatSubSession';
import {useSidebarSessionSelection} from './useSidebarSessionSelection';
import {useSessionSearchNav} from './useSessionSearchNav';
import {flushSplitPaneDraft} from './splitPaneDraftHandover';
import {useSessionCore} from './useSessionCore';
import type {ChatCommand} from '../../services/dto/chat_command';
import type {DraftImageRef, SessionAttachmentRef} from '../../services/draft';
import {draftImageUrl, fetchDraftImageFile} from '../../services/draft';
import {useDraftSession} from '../../composables/useDraftSession';
import {useChatCollaboration} from '../../composables/useChatCollaboration';
import {useExecutionBindingLock} from '../../composables/useExecutionBindingLock';
import {useWorkspaceSwitch} from '../../composables/useWorkspaceSwitch';

import {useUserConfigStore} from '../../stores/userConfigStore';
import {useTheme} from '../../composables/useTheme';
import {t} from '../../i18n';
import {useReasoningEffort} from '../../composables/useReasoningEffort';
import {useContextWindow} from '../../composables/useContextWindow';
import {useDesktopNotification} from '../../composables/useDesktopNotification';
import {useConfirm} from '../../composables/useConfirm';
import {classifyResult, resolveUserFacingMessage} from '../../services/interceptor';

import {isPersistedSessionId, toServerId, toServerSessionId} from '../../utils/ids';
import {isOk} from '../../utils/api';
import {adoptAcceptedAttachments, toOptimisticMessageAttachment} from '../../utils/messageAttachment';

import type {ChatInputCommands} from '../../types/chatInputCommands';
import type {ProjectPagePreviewApi} from '../../types/projectPagePreview';
import type {BeforeSendPrepareResult} from './useWorkspaceBranch';
import type ScrollCursorLoader from '../../components/common/ScrollCursorLoader.vue';
import type ChatMessageList from '../../components/chat/ChatMessageList.vue';

export interface ChatViewTemplateRefs {
  subSessionPanelVisible?: Readonly<Ref<boolean>>;
  inputAreaRef?: Ref<ChatInputCommands | null>;
  messagesContainerRef?: Ref<InstanceType<typeof ScrollCursorLoader> | InstanceType<typeof ChatMessageList> | any>;
  /** 当前会话是否绑定了外部 ACP 智能体（由输入区解析后同步）。 */
  isExternalAgent?: Ref<boolean>;
  /** 应用级预览状态：「面板展开且有网页标签」是浏览器 HUD 推送的唯一开关。 */
  pagePreview?: ProjectPagePreviewApi;
}

/**
 * 会话视图组合式入口（编排层）。
 *
 * <p>本函数只做「装配 + 跨模块胶水」，不含业务实现。职责按模块拆分：</p>
 * <ul>
 *   <li>{@link useChatWorkspace} —— 工作空间、模型/权限配置、初始化加载</li>
 *   <li>{@link useChatSessionList} —— 会话增删改查与切换</li>
 *   <li>{@link useChatSubSession} —— 子会话面板</li>
 *   <li>{@link useChatHistory} —— 历史分页</li>
 *   <li>{@link useChatScroll} —— 滚动</li>
 *   <li>{@link useChatSending} —— 发送与中止</li>
 * </ul>
 *
 * <p>协议渲染层（v2/v3 投影、SSE 事件流、卡片状态机）已整体移除，消息正文的唯一来源是
 * 会话实体的 {@code messages}，由历史接口写入。实时事件接入留待新的渲染系统实现。</p>
 *
 * <p>用户配置（模型 / 访问档位 / 思考强度 / 主题 / 权限策略）的真值统一在
 * {@link useUserConfigStore}，本函数不再持有配置 ref。</p>
 *
 * <p>本组件是路由首页（{@code '/'}），没有父层消费方，因此不再有 props 与 emits。</p>
 */
export function useChatView(templateRefs?: ChatViewTemplateRefs) {
  // ---------- 主题与思考强度（真值在 userConfigStore） ----------
  const { isDark: sharedIsDark, transitionTheme: transitionSharedTheme } = useTheme();
  const {
    reasoningEffort,
    reasoningEffortPending,
    handleUpdateReasoningEffort,
  } = useReasoningEffort();
  const {
    contextWindow,
    contextWindowPending,
    handleUpdateContextWindow,
  } = useContextWindow();
  const userConfig = useUserConfigStore();
  const { notice } = useConfirm();

  // ---------- 本地响应式状态（视图自有，不来自全局配置） ----------
  const localSessions = ref<ChatSession[]>([]);
  const localActiveId = ref<string | null>(null);
  const localModels = ref<ModelConfig[]>([]);
  const localWorkspaces = ref<WorkspaceVO[]>([]);
  const localActiveWorkspaceId = ref<string | number | null>(null);
  /**
   * 初始化列表（会话 / 工作区 / 模型）是否已落地：三份数据在同一次提交里写完后置位，页面级不复位。
   *
   * <p>三处消费：①状态流据此判断「列表里找不到」是不是权威结论（未落地时只缓存状态、不建行）；
   * ②侧栏工作区区域据此渲染骨架屏，区分「还在加载」与「确实一个工作区都没有」；
   * ③失败提示同样以它为前提。两份输入同时提交，故一个信号足够，不要再拆出第二个布尔。</p>
   */
  const initialListsSettled = ref(false);
  /**
   * 写接口返回的权威会话视图落回本地实体。
   *
   * <p>执行绑定（团队 / 单 Agent）就是会话行上的字段，写成功后以服务端
   * 回值落库为准 —— 不能只改本地，否则一旦服务端归一了取值，界面就与库里分岔。</p>
   */
  const applySessionExecutionBinding = (vo: SessionVO): void => {
    const index = localSessions.value.findIndex(item => item.id === String(vo.id));
    if (index < 0) return;
    const target = localSessions.value[index];
    target.teamId = vo.teamId ?? null;
    target.executorAgentId = vo.executorAgentId ?? null;
    target.executorAgentName = vo.executorAgentName ?? null;
    target.externalPeerKey = vo.externalPeerKey ?? null;
  };

  const displayIsDark = computed(() => sharedIsDark.value);

  // ---------- 草稿会话与工作空间切换（唯一入口，见两个 composable 的注释） ----------
  const draftSession = useDraftSession({
    localSessions,
    localActiveId,
    localActiveWorkspaceId,
    localWorkspaces,
  });
  const ensureDraftSession = draftSession.ensureDraftSession;
  const {switchingWorkspace, switchWorkspaceTo, syncWorkspaceId} = useWorkspaceSwitch({
    localActiveWorkspaceId,
    ensureDraftSession: workspaceId => ensureDraftSession(workspaceId),
  });
  const creatingSession = draftSession.creating;

  /** 消息容器：滚动跟随与分页补偿都由内核驱动（模板未挂载时给空 ref）。 */
  const messagesContainerRef = templateRefs?.messagesContainerRef ?? ref<any>(null);
  /** 输入区命令面（未挂载时为 null）：草稿的正文与附件都只经它读写，不另存第二份。 */
  const inputCommands = (): ChatInputCommands | null => templateRefs?.inputAreaRef?.value ?? null;

  // ---------- 单会话内核（与侧栏对话 / 分屏同一份实现，见 useSessionCore） ----------
  /**
   * 内核读的就是主视图自己的会话列表：当前会话与侧栏那一行是同一个响应式对象，没有第二份正文。
   *
   * <p>主视图独有的能力（子会话抽屉、待发送队列、任务结果通知、浏览器 HUD、用量审计快照、
   * 上下文事实、草稿会话）全部走 {@link SessionCoreExtensions} 挂进去。钩子都是**闭包延迟读取**：
   * 它们引用的那些模块在本函数更靠下的位置才创建，装配期不会被同步解引用（不会撞上 TDZ）。</p>
   */
  const core = useSessionCore({
    sessions: localSessions,
    activeId: localActiveId,
    messagesContainerRef,
    inputCommands,
    isExternalAgent: templateRefs?.isExternalAgent,
    // 看子会话时也订阅同一个根：同一事件被两条连接双投会双写正文。
    streamSessionId: session => resolveRootSessionId(session),
    extensions: {
      // 上下文事实不属于聊天状态机：命中即结束本帧（用量审计快照已由内核统一消费）。
      consumeEventBeforeDispatch: event => contextFacts.accept(event),
      onEventAfterDispatch: (event) => {
        subTaskProgress.onEvent(event);
        outcomeNotifications.onEvent(event);
        browserAgentHud.onEvent(event);
      },
      onBackgroundTaskEvent: (event) => { subTaskProgress.onTaskChanged(event); },
      onPendingQueueChanged: (event) => { pendingQueue.onQueueChanged(event); },
      onStreamSettled: (_sessionId, kind) => {
        subTaskProgress.refresh();
        // 断线期间后端不补发：队列必须在这里补一次，否则被消费掉的排队消息会一直挂在面板上。
        if (kind === 'resubscribed') void pendingQueue.refresh();
      },
      onSubSessionDiscovered: (subVO) => {
        console.info('动态发现并挂载子代理会话:', subVO.id, subVO.name);
      },
      // 子会话终态后立刻把它的轮次摘要拉回权威状态：组尾工具条读的是轮次状态，
      // 不刷新就会出现「外层已完成、里面还执行中」。
      onSubSessionTerminated: (subId) => { void subSession.handleSubSessionTerminated(subId); },
      reconcileSubSessions: ownerSessionId => subSession.refreshViewedSubSessionHistory(ownerSessionId),
      // 还没会话时上传附件/图片：取（幂等建）一条草稿会话。
      resolveDraftSessionId: async () => {
        const result = await ensureDraftSession();
        return result.ok ? result.sessionId : null;
      },
      draftSessionId: () => localActiveId.value,
      // 执行落回 IDLE 终态时释放浏览器 HUD 控制权与标签归属（SUSPENDED 挂起等待人工介入时不触发）。
      onLeaveRunning: () => { browserAgentHud.release(); },
    },
  });

  const {
    // 会话与展示
    current: currentActiveSession,
    displayedMessages,
    messageTurnMap,
    lastAssistantIndex,
    // 任务进度
    backgroundTasks,
    checklist,
    // 草稿
    draft,
    // 滚动与历史
    shouldAutoScroll,
    isNearBottom,
    isLoadingMoreHistory,
    historyLoadError,
    handleLoadMoreHistory,
    handleRetryLoadMoreHistory,
    reconcileSessionAfterStream,
    invalidateReconcile,
    seedContextUsageFromTree,
    handleMessagesScroll,
    handleMessagesWheel,
    handleTouchStart,
    handleTouchMove,
    scrollToBottomForce,
    scrollToInitialAnchor,
    disableAutoScroll,
    handleScrollToBottomClick,
    resetScrollAnchors,
    outlineHighlightId,
    userMessageRevision,
    clearOutlineHighlight,
    handleJumpToUserMessage: coreJumpToUserMessage,
    // 事件流与发送
    streamHealthState,
    streamRouter,
    ensureSubscribed,
    reconnectStream: handleReconnectStream,
    sending,
    setOptimisticSend,
    dropOptimisticMessage,
    executionControls,
    pausedActions,
    pauseControl,
    isCompacting,
    handleCompactContext,
    handleExportSession,
    decideToolCall,
    answerChoices,
  } = core;

  /**
   * 执行绑定的唯一锁定判据：会话运行中（含挂起）或提交在途。
   *
   * <p>与后端 {@code SessionExecutionGuard} 同口径，锉住团队 / 单 Agent 两组控件；
   * 发送意图不锁（见 {@code useSessionExecutionBinding}）。</p>
   */
  const bindingLock = useExecutionBindingLock({
    session: () => currentActiveSession.value ?? undefined,
    isSubmitting: () => sending.isSubmitting.value,
  });

  /**
   * 输入区的协作身份（协作团队 + 单 Agent）与新建团队弹窗：落库实现与侧栏对话面板同一份，
   * 见 {@link useChatCollaboration}。展示值全部从当前会话行派生，没有本地镜像。
   */
  const collaboration = useChatCollaboration({
    sessionId: () => {
      const session = currentActiveSession.value;
      return session && isPersistedSessionId(session.id) ? session.id : null;
    },
    session: () => currentActiveSession.value ?? undefined,
    bindingLocked: () => bindingLock.bindingLocked.value,
    apply: applySessionExecutionBinding,
    ensureSession: () => ensureBoundSession(),
  });
  /** 当前会话绑定的团队：从会话行派生（唯一真源 {@code session.team_id}），不存在本地镜像。 */
  const selectedTeamId = collaboration.selectedTeamId;

  const pendingQueueSessionId = computed(() => {
    const session = currentActiveSession.value;
    if (!session || !isPersistedSessionId(session.id) || resolveRootSessionId(session) !== String(session.id)) return null;
    return String(session.id);
  });
  const pendingQueue = usePendingChatQueue(pendingQueueSessionId);

  const subSession = useChatSubSession({ currentActiveSession });
  useApplicationSessionState(localSessions, localActiveId, computed(() => {
    if (subSession.isSubSessionDetailOpen.value) return subSession.selectedSubSessionForDetail.value?.id ?? null;
    return subSession.isSubPanelOpen.value && templateRefs?.subSessionPanelVisible?.value !== false
      && !subSession.isLoadingSubMessages.value && !subSession.subMessagesError.value
      ? subSession.activeViewingSubSessionId.value : null;
  }), { listSettled: initialListsSettled });
  /**
   * 子会话任务进度的目标：详情抽屉在最上层，开着时按抽屉里的子会话查；否则按面板里选中的成员查。
   * 两处展示共用这一份数据源与事件订阅，不各开一套请求。
   */
  const viewedSubTaskSession = computed(() => subSession.isSubSessionDetailOpen.value
    ? subSession.selectedSubSessionForDetail.value
    : subSession.activeViewingSubSessionVO.value);
  const subTaskProgress = useSubSessionTaskProgress(
    viewedSubTaskSession,
    computed(() => subSession.isSubPanelOpen.value || subSession.isSubSessionDetailOpen.value),
  );

  // ---------- 工作空间 / 模型 / 权限 / 设置 ----------
  const workspace = useChatWorkspace({
    localSessions,
    localModels,
    localWorkspaces,
    localActiveWorkspaceId,
    initialListsSettled,
    switchWorkspaceTo,
    syncWorkspaceId,
    // 初始化后回到「未选中会话」态：会话列表归会话模块管，故以钩子回填。
    onInitialized: () => { localActiveId.value = null; },
  });

  // ---------- 通知跳转与上下文事实 ----------
  /**
   * 通知点击后的会话跳转入口。
   *
   * <p>{@link useChatSessionList} 在本函数更靠下的位置才创建，所以这里先留一个可变量，
   * 等它建好再回填 —— 用闭包引用会撞上 TDZ。</p>
   */
  let navigateToSession: ((sessionId: string) => void) | null = null;

  /** 任务结果通知（只在窗口不在前台时真正弹出，闸门由 composable 内部管）。 */
  const desktopNotify = useDesktopNotification({
    onActivate: (payload) => {
      if (payload.sessionId) navigateToSession?.(payload.sessionId);
    },
  });

  const outcomeNotifications = useChatOutcomeNotifications({
    session: currentActiveSession, notify: desktopNotify.notifyOutcome,
  });

  /**
   * 上下文事实卡片（左上角实时提示）。
   *
   * <p>框架把「上下文被改了什么 / 被重建」当事实发布，业务侧只做呈现：去重与上限淘汰全在
   * {@code ContextFactFeed} 里，卡片仅支持用户手动关闭，不自动计时消失。</p>
   */
  const contextFacts = useContextFacts();
  const hudTargetPreview = templateRefs?.pagePreview;
  const browserHudActive = ref(false);
  const browserAgentHud = createBrowserAgentHudBridge({
    onFirstBrowserTool: () => {
      if (!userConfig.browserSettings.autoOpenPanel) return;
      if (hudTargetPreview && !hudTargetPreview.open.value) {
        hudTargetPreview.openAddress();
      }
    },
    onActiveChange: (active) => {
      browserHudActive.value = active;
    },
  });
  /**
   * HUD 只服务于展开着的网页标签：预览面板收起或没有页面标签时整条链路静默，
   * 否则每个思考增量都会换回一次 `applied:false` 的空转 IPC。
   */
  if (hudTargetPreview) {
    watch(
      () => hudTargetPreview.open.value && hudTargetPreview.tabs.value.length > 0,
      (available) => browserAgentHud.setTargetAvailable(available),
      {immediate: true},
    );
  }


  /**
   * 把输入区的界面事件翻译成请求命令。
   *
   * <p>界面层不知道 sessionId/workspaceId 这些上下文，由这里补齐；团队身份走会话绑定，
   * 不作为请求参数下发。</p>
   */
  const buildCommand = (
    input: string,
    plan: boolean,
    draftImageIds: string[],
    attachmentIds: string[] = [],
    inputSchemas: ChatInputSchema[] = [],
  ): ChatCommand => {
    return {
      input,
      sessionId: toServerSessionId(localActiveId.value),
      workDir: '',
      workspaceId: toServerId(localActiveWorkspaceId.value),
      plan,
      draftImageIds,
      attachmentIds,
      inputSchemas: inputSchemas.length ? inputSchemas : undefined,
    };
  };

  const handleUpdateAgent = collaboration.handleUpdateAgent;

  let ensuringSessionPromise: Promise<ChatSession> | null = null;

  /**
   * 确保当前根会话已绑定后端持久化实体（未绑定时取/建草稿会话）。
   *
   * <p><b>建会话只走 {@link ensureDraftSession} 一条路</b>（后端 ensureDraft 幂等）：
   * 这里若自己再 POST 一次 /session/create，同一工作空间就会多出一条空会话行。</p>
   *
   * <p><b>这里不乐观写 runStatus=RUNNING</b>：受理是同步的，POST 窗口由
   * {@code isSubmitting} 覆盖，而 RUNNING 必须来自受理回执与执行事件 ——
   * 提前乐观写会让 {@code isSending} 在发送前就为真，把本次发送自己挡在门外。</p>
   */
  const ensureBoundSession = async (
    ensureOptions?: { requireWorkspace?: boolean },
  ): Promise<ChatSession> => {
    const session = currentActiveSession.value;
    if (session && isPersistedSessionId(session.id)) {
      if (ensureOptions?.requireWorkspace && !toServerId(session.workspaceId)) {
        throw new Error('当前会话未绑定项目工作空间，请先新建会话并选择项目工作空间后再保存或使用 AI 协同');
      }
      return session;
    }

    if (ensureOptions?.requireWorkspace && !toServerId(localActiveWorkspaceId.value)) {
      throw new Error('请先在左侧选择或创建项目工作空间，再保存或使用 AI 协同');
    }

    if (ensuringSessionPromise) {
      return ensuringSessionPromise;
    }

    // 单飞合并并发触发：连续点击保存或发送只会拿到同一条草稿会话。
    const task = (async (): Promise<ChatSession> => {
      const result = await ensureDraftSession();
      if (!result.ok) {
        throw new Error(result.message || t('chat.view.createSessionFailed'));
      }
      // 必须返回响应式实例：直接返回裸对象会让 StreamSessionRouter 把流式渲染写到
      // 未被 Vue 代理的 messages 上，触发不了重渲染（表现为「发消息后页面空白」）。
      const created = localSessions.value.find(item => item.id === result.sessionId);
      if (!created) {
        throw new Error(t('chat.view.createSessionFailed'));
      }
      // 这条会话是为输入区当前内容（正文/图片）刚建出来的：认领它，别让随后的切换把内容冲掉。
      draft.adoptSession(created.id);
      return created;
    })();

    ensuringSessionPromise = task;
    try {
      return await task;
    } finally {
      if (ensuringSessionPromise === task) {
        ensuringSessionPromise = null;
      }
    }
  };

  /**
   * 为预览面板按需绑定已持久化会话（要求已选定工作空间，否则只提示不创建空会话）。
   *
   * <p>{@code titleSeed} 仅为满足面板回调签名保留：会话名由后端草稿会话决定，
   * 前端不再自己起名（起名等于造一份与后端不一致的实体）。</p>
   */
  const ensurePreviewSession = async (_titleSeed?: string): Promise<string> => {
    const session = await ensureBoundSession({ requireWorkspace: true });
    return String(session.id);
  };

  /**
   * 一条消息被服务端受理后，会话自身的对齐：摘掉草稿标识 + 列表以库为准。
   *
   * <p>两条受理路径共用这一份 —— 输入区发送，以及本端没有参与发送的旁路投递（行评论送审）。
   * 差异只在「有没有乐观气泡、输入区草稿要不要清」，会话本身的对齐动作必须同一份。</p>
   *
   * <p>首条消息受理后后端已清 {@code draft_key}：本地要跟着摘掉 {@code isDraft}，
   * 这条会话才会进侧栏树。**不能提前乐观置位** —— 受理被拒时草稿仍在，置了就等于
   * 凭空造出一条「已转正」的假会话。转正这一刻后端已经按首条提问改过名、按 update_time
   * 重排过：名字与组内位置都只认库，前端不自己起名、不自己排序。</p>
   *
   * @param sessionId 受理落到的会话
   */
  const applyAcceptedSession = (sessionId: string): void => {
    const target = localSessions.value.find(item => item.id === sessionId);
    if (!target) return;
    const promoted = target.isDraft === true;
    target.isDraft = false;
    if (promoted) void sessionList.reconcileSessionList();
  };

  /**
   * 旁路投递（行评论送审）被受理后对齐本地状态。
   *
   * <p>这类投递不经过 {@link handleSendMessage}：本端没有乐观气泡、没有输入区草稿要清，
   * 也不订阅目标会话的事件流。少了这一步，用户看到的就是「消息确实发出去了，
   * 但新会话要刷新才出现」—— 草稿标识还挂着，侧栏树把它当草稿继续藏着，
   * 正文也没有回查入口。回查本身是幂等的，切过去照样能对齐，这里只是不再让用户手动切一趟。</p>
   *
   * @param sessionId 受理落到的会话
   */
  const handleExternalAcceptance = (sessionId: string | number): void => {
    const target = String(sessionId);
    applyAcceptedSession(target);
    if (String(currentActiveSession.value?.id ?? '') === target) {
      void reconcileSessionAfterStream(target);
    }
  };

  /** 发送编排在途：POST 展开前擋住连点（与内核的 isSubmitting 不同，它含草稿会话建立等本地等待）。 */
  const preparingSend = ref(false);
  /** 发送前置钩子（如工作树按需创建），由宿主在依赖初始化后注入。 */
  let beforeSendPrepareHook: (() => Promise<BeforeSendPrepareResult>) | null = null;
  const setBeforeSendPrepare = (hook: (() => Promise<BeforeSendPrepareResult>) | null): void => {
    beforeSendPrepareHook = hook;
  };

  const handleSendMessage = async (
    text: string,
    plan: boolean,
    _teamId?: string | number | null,
    _agentId?: string | number | null,
    images: DraftImageRef[] | null = [],
    attachments: SessionAttachmentRef[] = [],
    inputSchemas: ChatInputSchema[] = [],
    fromActiveQueue = false,
  ): Promise<boolean> => {
    if (preparingSend.value || executionControls.resending.value || executionControls.editTarget.value) return false;
    preparingSend.value = true;
    const requestedSessionId = localActiveId.value;
    try {
      const draftImages = images ?? [];
      const uploadedAttachments = attachments ?? [];
      const submittedSchemas = cloneInputSchemas(inputSchemas);
      const optimisticAttachments = uploadedAttachments.map(toOptimisticMessageAttachment);
      const queuePlaceholderText = text
        || uploadedAttachments.map(item => item.name).join('、')
        || (submittedSchemas.length ? '图片/代码评论' : '');
      // 1. 若当前会话未绑定，取（幂等建）草稿会话（拿权威雪花 id）
      const session = await ensureBoundSession();
      if (localActiveId.value !== requestedSessionId && requestedSessionId !== null) {
        // 会话在等待期间被用户切走：命令必须落到发起时那个会话，否则会串到别人头上。
        return false;
      }
      // 2. 发送前置钩子：只做本地意图校验并交回工作树意图，建树由服务端在受理事务里完成。
      let worktreeIntent: { branch: string; createBranch: boolean } | null = null;
      let commitWorktree: (() => void) | undefined;
      if (beforeSendPrepareHook) {
        const prepared = await beforeSendPrepareHook();
        if (!prepared.proceed) {
          return false;
        }
        worktreeIntent = prepared.worktree ?? null;
        commitWorktree = prepared.commit;
      }
      if (worktreeIntent && !session.isDraft) {
        // 工作树只对待发草稿会话成立：已转正的会话有自己的历史与工作目录。
        void notice(t('chat.input.branchWorktreeDraftOnly'));
        return false;
      }
      streamRouter.bindRootSession(session);
      // 「这一条会不会进队列」在点击这一刻就能判：会话在跑，或队列里已经压着消息
      // （后端入队判据是「准入被拒 或 hasPending」，队列非空是硬保证）。
      // 判成入队就不必把「事件流就绪」当成硬前置 —— 入队回执自带 pendingId，
      // 队列渲染靠随后的 GET，事件流只是后续变化的通知。
      const expectQueued = !fromActiveQueue && (
        sending.isSending.value
        || isSessionRunning(session.runStatus)
        || (pendingQueue.snapshot.value?.entries.length ?? 0) > 0);
      // 点击即占位：从这一刻到快照回来之间，面板必须有一条「正在加入队列」的实物，
      // 否则用户面对的是空面板，纯靠 RTT 喂等待感。
      if (expectQueued) pendingQueue.beginLocalEnqueue(queuePlaceholderText);
      const showOptimistic = !expectQueued
        && !isSessionRunning(session.runStatus)
        && !pendingQueue.snapshot.value?.entries.length;
      // 乐观气泡的预览用服务端草稿图片地址：本地 objectURL 会随输入区清空被 revoke，
      // 气泡随即裂图；而草稿地址跨对账一直有效。
      const imageUrls = draftImages.map(image => draftImageUrl(session.id, image.id));
      const optimistic = showOptimistic
        ? streamRouter.pushUserMessage(text, imageUrls, optimisticAttachments, submittedSchemas)
        : undefined;
      setOptimisticSend(!!optimistic);
      // 「用户刚发了消息」是明确意图，必须在这里贴底：乐观气泡是原地 push，messages 数组引用不变，
      // 下面那段 watch(displayedMessages) 收不到这次变化（它连「最后一条是 user」都判断不到）。
      // 在发送动作上强制贴底，顺带把 shouldAutoScroll 打开，后续运行骨架与流式增量才会继续跟随。
      if (optimistic) scrollToBottomForce();

      // 3. 同步受理：先等该根会话订阅就绪（READY），再 POST /a/completion/commands。
      //    受理返回的 sessionId / turnId 是权威值，后续事件与历史都按 turnId 对齐。
      //    预期入队时这一步只做短等待（见 useChatSending.QUEUE_READY_TIMEOUT_MS）。
      const command = buildCommand(
        text,
        plan,
        draftImages.map(image => image.id),
        uploadedAttachments.map(item => item.id),
        submittedSchemas,
      );
      command.sessionId = session.id;
      if (worktreeIntent) command.worktree = worktreeIntent;
      const acceptance = await sending.handleSendMessage(command, {expectQueued});
      if (!acceptance) {
        // 用户在这些本地等待里点了取消：命令从未发出，服务端没有这条消息。
        // 乐观气泡必须撤掉，否则会留一条「永远等不到回答」的幽灵提问。
        if (sending.cancelRequested.value && optimistic) dropOptimisticMessage(session, optimistic);
        return false;
      }
      if ('stopped' in acceptance) {
        // 服务端按停止意图拒绝了这一轮：什么都没落库，乐观气泡必须撤掉。
        // 这与「受理失败」不同 —— 失败要保留输入并提示重试，停止是用户自己的决定。
        if (optimistic) dropOptimisticMessage(session, optimistic);
        return false;
      }
      if ('pendingId' in acceptance) {
        // 空闲状态可能在请求途中变化，待发送项只由后端队列展示。
        if (optimistic) dropOptimisticMessage(session, optimistic);
        // 先交接再回查：占位要活着撑到这份快照回来，正式行与它同一帧换手。
        pendingQueue.confirmLocalEnqueue();
        void pendingQueue.refresh(acceptance.sessionId);
      } else {
        // 走到这里说明这一条其实被直投执行了：预判入队时我们跳过了就绪等待，
        // 必须补一次（这次用正常超时），否则首帧事件会推给空桶。只在误判窗口发生。
        if (expectQueued) await ensureSubscribed(acceptance.sessionId);
        // 首条命令在新工作树中启动：服务端已在受理事务里建树并把会话 cwd 迁到工作树目录，
        // 把这个权威目录写回本地会话，并收口本轮的工作树意图。
        if (acceptance.cwd && acceptance.cwd !== session.cwd) {
          session.cwd = acceptance.cwd;
          session.workDir = acceptance.cwd;
        }
        if (worktreeIntent) {
          commitWorktree?.();
        }
        if (optimistic) {
          const displayed = session.messages.find(message => message.id === optimistic.id);
          if (displayed) {
            displayed.turnId = acceptance.turnId;
            // 草稿图片字节已随落库被清：气泡里的图片当场换成回执带回的权威附件，
            // 否则那段窗口里图片指向已删文件，显示成裂图。
            adoptAcceptedAttachments(displayed, acceptance.userAttachments);
            if (acceptance.userInputSchemas?.length) {
              displayed.inputSchemas = cloneInputSchemas(acceptance.userInputSchemas);
            }
          }
        } else if (String(currentActiveSession.value?.id) === acceptance.sessionId) {
          void reconcileSessionAfterStream(acceptance.sessionId);
        }
      }
      // 受理成功（不论直达还是入队）＝这条草稿已经交出去：清空服务端草稿的正文与图片引用，
      // 否则下次进会话会把刚发出去的内容又灌回输入框。
      draft.clearAfterSend();
      applyAcceptedSession(acceptance.sessionId);
      return true;
    } catch (err) {
      console.error('发送消息失败:', err);
      void notice(resolveUserFacingMessage(err, t('chat.view.createSessionFailedRetry')));
      return false;
    } finally {
      // 占位只在「没交接出去」的出口撤（失败 / 取消 / 停止）；已交接的由快照撤。
      pendingQueue.endLocalEnqueue();
      setOptimisticSend(false);
      preparingSend.value = false;
    }
  };

  /**
   * 会话忙时把消息存入后端待发送队列。
   *
   * <p>图片只交草稿图片 id（{@code draftImageIds}）：字节已经落在会话草稿里，
   * 后端入队时按 id 取，前端不再重传一遍。</p>
   */
  const handleQueueMessage = (text: string, plan: boolean,
                              agentId: string | number | null | undefined,
                              images: DraftImageRef[],
                              attachments: SessionAttachmentRef[] = [],
                              inputSchemas: ChatInputSchema[] = []) =>
    handleSendMessage(text, plan, null, agentId, images ?? [], attachments ?? [], inputSchemas ?? [], true);

  /**
   * 编辑态提交：把输入框内容原位写回队列里的那一条（`PUT`）。
   *
   * <p>执行体与计划模式按「现在发一条新消息」的同一口径取当前会话的绑定（
   * 会话 {@code executor_agent_id} 与本次 {@code plan}），否则编辑期间换了执行体，队列里那条仍按旧身份派发
   * —— 界面上写着 A，实际跑的是 B。模型不在请求里：本轮用哪个模型由服务端记录解析。</p>
   *
   * <p>新增图片仍要按文件下发（队列接口收 multipart 文件），所以这里把草稿图片的字节取回来
   * 再交出去：草稿是这批图的权威来源，不另存本地 File。</p>
   */
  const submitPendingEdit = async (pendingId: string, text: string, plan: boolean,
                                   keepAttachmentIds: string[] | undefined,
                                   images: DraftImageRef[],
                                   attachmentIds: string[] = []): Promise<boolean> => {
    const sessionId = localActiveId.value;
    const addedFiles: File[] = [];
    if (sessionId) {
      for (const image of images) {
        const file = await fetchDraftImageFile(sessionId, image);
        if (file) addedFiles.push(file);
      }
    }
    return pendingQueue.update(pendingId, {
      input: text,
      keepAttachmentIds,
      images: addedFiles,
      attachmentIds,
      plan,
      agentId: selectedAgentId.value ?? null,
    });
  };

  /**
   * 重发一条「未发送」的提问。
   *
   * <p>先移除那条幽灵气泡，再走完整发送链路：新气泡由发送链路自己 push，受理成功后
   * 绑定权威 turnId。不复用旧气泡 —— 复用会让「未发送」标记跟着进历史，与后端事实冲突。</p>
   *
   * <p>只重发文本：被拒的那次请求带不走附件（文件随上一次 multipart 一起消失）。</p>
   */
  const handleResendUnsent = async (messageId: string): Promise<void> => {
    const target = currentActiveSession.value?.messages?.find(message => message.id === messageId);
    if (!target || target.unsent !== true) return;
    const text = target.content;
    streamRouter.removeUnsentUserMessage(messageId);
    await handleSendMessage(text, false);
  };

  // ---------- 会话列表 ----------
  // 延迟回指搜索定位：sessionList 先于 searchNav 实例化，切走会话时同步收起旧定位态。
  let beforeSwitchSearchNav: ((nextId: string) => void) | null = null;
  let clearSearchNavRef: (() => void) | null = null;

  const sessionList = useChatSessionList({
    localSessions,
    localActiveId,
    localActiveWorkspaceId,
    beforeSwitchSession: async (nextId) => {
      beforeSwitchSearchNav?.(nextId);
      clearOutlineHighlight();
      sending.abortInFlight();
      subSession.resetSubSessionView();
      // 切走即作废在途回查响应：它们属于上一个会话的世界，写回来就是串会话。
      invalidateReconcile();
      // 目标会话正开在分屏里：先让分屏把草稿落盘，下面的切会话（读库）才读到刚打的内容。
      await flushSplitPaneDraft(nextId);
    },
    // 「当前会话是否正在生成」用 isSending（受理在途 或 会话运行中）。
    isGenerating: () => sending.isSending.value,
    scrollToBottomForce,
    scrollToInitialAnchor,
    seedContextUsageFromTree,
    resetScrollAnchors,
    onNewSession: () => {
      clearSearchNavRef?.();
      clearOutlineHighlight();
      subSession.resetSubSessionView();
    },
    ensureDraftSession,
    switchWorkspaceTo,
    syncWorkspaceId,
    creating: creatingSession,
  });

  // 会话列表就绪后回填通知跳转入口：用户点通知 → 切到产生该通知的会话
  navigateToSession = (sessionId: string) => { void sessionList.handleSelectSession(sessionId); };

  const searchNavController = useSessionSearchNav({
    localSessions,
    localActiveId,
    currentActiveSession,
    messagesContainerRef,
    selectSession: sessionList.handleSelectSession,
    closeSubPanel: () => { subSession.isSubPanelOpen.value = false; },
    selectSubSession: subSession.handleSelectSubSessionOption,
    disableAutoScroll,
  });
  beforeSwitchSearchNav = searchNavController.handleBeforeSwitchSession;
  clearSearchNavRef = searchNavController.clearSearchNav;

  const effectiveHighlightedMessageId = computed<string | null>(
    () => searchNavController.highlightedMessageId.value ?? outlineHighlightId.value,
  );

  /** 从右侧提问历史轨道点击条目：先收起搜索定位态，再复用内核跨页补拉与高亮。 */
  const handleJumpToUserMessage = async (messageId: string): Promise<void> => {
    if (!messageId) return;
    searchNavController.clearSearchNav();
    await coreJumpToUserMessage(messageId);
  };

  const handleSelectSidebarSessionBase = useSidebarSessionSelection({
    sessions: localSessions,
    activeId: localActiveId,
    selectSession: sessionList.handleSelectSession,
    selectSubSession: subSession.handleSelectSubSessionOption,
    closeSubPanel: () => { subSession.isSubPanelOpen.value = false; },
  });
  const handleSelectSidebarSession = async (id: string) => {
    searchNavController.clearSearchNav();
    clearOutlineHighlight();
    await handleSelectSidebarSessionBase(id);
  };


  // ---------- 展示层派生（续） ----------
  /** 上下文用量指示器数据（输入框模型选择器左侧展示）：内核同一份派生，此处只换个对外名字。 */
  const contextUsageIndicator = core.contextUsage;

  /** 对外透传团队委派子会话面板。 */
  const activeSubSessionTurnMap = subSession.activeSubSessionTurnMap;

  const hasMessages = computed(() => !!displayedMessages.value?.length || sessionList.isLoadingCurrentSession.value);

  /**
   * 顶栏项目名成为项目切换下拉的判据（带下拉箭头、可切换）：只在「还没落库消息」的会话里成立。
   *
   * <p>草稿会话放行：选项目不是给当前会话改绑工作区（后端建库即锁定 workspaceId），
   * 而是切到目标工作区自己的草稿行（{@code switchWorkspaceTo}）。已转正的会话一律不给，
   * 否则用户会以为能把老会话挪到别的目录。</p>
   */
  const canChangeWorkspace = computed(() => {
    if (subSession.activeViewingSubSessionId.value !== null) return false;
    if (sessionList.isLoadingCurrentSession.value || subSession.isLoadingSubMessages.value) return false;
    if (displayedMessages.value.length > 0) return false;
    const active = currentActiveSession.value;
    if (!active) return true;
    return active.isDraft === true;
  });

  // ---------- 输入区与团队 ----------
  const inputAreaRef = templateRefs?.inputAreaRef ?? ref<ChatInputCommands | null>(null);
  const {
    isTeamModalOpen,
    openTeamModal: handleOpenTeamModal,
    handleTeamCreated,
    handleUpdateTeam,
    bindingLocked,
  } = collaboration;

  const handleSelectPrompt = (promptText: string) => {
    inputAreaRef.value?.setInputText(promptText);
  };

  /**
   * 切换明暗主题：内存态交给 {@link useTheme}，持久化交给全局配置。
   *
   * <p>两边都写是必要的：{@code useTheme} 管的是文档根节点类名（首屏就要生效，不能等网络往返），
   * store 管的是「下次打开还记着」。</p>
   */
  const handleToggleTheme = () => {
    const next = sharedIsDark.value ? 'LIGHT' : 'DARK';
    transitionSharedTheme(next === 'DARK' ? 'dark' : 'light');
    void userConfig.patch('renderTheme', next, { renderTheme: next });
  };

  // ---------- 组件销毁清理（内核自己那一份流与定时器由 useSessionCore 收） ----------
  onBeforeUnmount(() => {
    browserAgentHud.dispose();
  });

  /**
   * 配置类展示字段必须是 computed，不能在 setup 里直接读一次值。
   *
   * <p>Pinia setup store 的 ref 只在**响应式上下文**（模板 / computed / watch）里读取才建立依赖；
   * 在 setup 顶层直接读拿到的是**取值快照**，而配置是挂载后才异步载入的 —— 直接读会把
   * 「载入前」的 null 永久固化。症状：界面按死值为空渲染，数据早已到位却看不见。</p>
   */
  const selectedAgentId = collaboration.selectedAgentId;
  // 权限档位是内置默认智能体记录上的属性（全局权限就是它的那一档）：展示值读 userConfigStore（与安全中心同一处真源）
  const accessMode = computed<AgentPermissionMode>(() => userConfig.permissionMode);
  // 档位含义随执行环境变化，输入区徽标必须一起拿到（同样不能读成取值快照）
  const envType = computed(() => userConfig.envType);

  /**
   * 输入区权限上拉框切档。
   *
   * <p>写的是内置默认智能体（未指定智能体时执行会话的那个）的权限档位：它管所有未绑定其他执行体的
   * 会话，也就是原来的全局档位；乐观更新与失败回滚由 store 负责，界面不会停在一个没落库的档位上。</p>
   */
  const handleUpdateAccessMode = async (mode: AgentPermissionMode): Promise<void> => {
    await userConfig.patch('permissionMode', mode, {});
  };

  /**
   * 当前会话进行中的目标正文（null = 没有目标）。
   *
   * <p>只是界面投影：权威事实在后端 `session_goal` 表，判定由后端判定器推进。
   * 前端**不得**自己把目标改成已完成，也不得在拿不到快照时伪造一个。</p>
   */
  const activeGoal = ref<string | null>(null);

  /** 只认 ACTIVE：已完成/卡住/撤销的目标不再占据输入区。 */
  const applyGoalSnapshot = (snapshot: SessionGoalVO | null): void => {
    activeGoal.value = snapshot && snapshot.status === 'ACTIVE' ? snapshot.goalText : null;
  };

  /**
   * 目标读写的单调序号：换会话、设定、撤销都会推进它。
   *
   * <p>缺会话时设定目标会先取/建草稿会话并切过去，那次切换会引发一次目标读，它与紧随其后的写
   * 天然竞争：迟到的读回执（那一刻库里还没有目标）一旦落地，徽标就被抹成「没有目标」。</p>
   */
  let goalEpoch = 0;

  const loadGoal = async (sessionId: string | number): Promise<void> => {
    const epoch = ++goalEpoch;
    try {
      const result = await GoalAPI.current(sessionId);
      // 期间用户可能已经切走、或刚设/撤过目标：比这次读更新的回执已经落地，丢弃本次。
      if (epoch !== goalEpoch) return;
      applyGoalSnapshot(isOk(result?.code) ? (result.data ?? null) : null);
    } catch {
      // 读不到目标等同于「没有目标」：徽标不出现即可，没必要为一次展示查询弹失败提示。
      if (epoch === goalEpoch) activeGoal.value = null;
    }
  };

  /**
   * 设定当前会话的目标。
   *
   * <p>目标是会话级事实，但「界面上没选中会话」不等于「没有会话」：草稿会话不进侧栏列表，
   * 首屏一行都不是选中态时后端仍有这条暂存位。缺会话就走唯一的建法 {@link ensureBoundSession}
   * （后端按 {@code draft_key} 幂等）取/建出来并切过去，再落目标。</p>
   */
  const handleSetGoal = async (goalText: string): Promise<void> => {
    let session = currentActiveSession.value;
    if (!session?.id || !isPersistedSessionId(session.id)) {
      try {
        session = await ensureBoundSession();
      } catch (err) {
        void notice(resolveUserFacingMessage(err, t('chat.command.goalFailed')));
        return;
      }
    }
    try {
      const result = await GoalAPI.set(session.id, goalText);
      // 同压缩：后端拒绝文案（目标过长、状态不允许）必须原样透出，不能退化成兜底文案。
      if (!result) throw new Error(t('chat.command.goalFailed'));
      const refusal = classifyResult(result);
      if (refusal) throw refusal;
      // 设定比在途的目标读更新：作废它们，回执直接落地。
      goalEpoch += 1;
      applyGoalSnapshot(result.data ?? null);
    } catch (err) {
      void notice(resolveUserFacingMessage(err, t('chat.command.goalFailed')));
    }
  };

  const handleClearGoal = async (): Promise<void> => {
    const session = currentActiveSession.value;
    if (!session?.id) return;
    try {
      await GoalAPI.abandon(session.id);
      // 与设定同理：在途的目标读不能把刚撤掉的目标读回来。
      goalEpoch += 1;
      activeGoal.value = null;
      void notice(t('chat.command.goalCleared'));
    } catch (err) {
      void notice(resolveUserFacingMessage(err, t('chat.command.goalFailed')));
    }
  };

  // 换会话就重读目标：它是会话级事实，跨会话沿用会让徽标显示别人的目标。
  watch(currentActiveSession, (session) => {
    activeGoal.value = null;
    // 会话已切走：在途的目标读一律作废（下面这次读自己会再推进序号）。
    goalEpoch += 1;
    if (session?.id != null) void loadGoal(session.id);
  }, {immediate: true});

  return {
    // 布局与设置
    isSidebarCollapsed: workspace.isSidebarCollapsed,
    /** 侧栏折叠的唯一写入口（顶栏、菜单、快捷键都走它，手动开合要清掉自动收起标记）。 */
    toggleSidebar: workspace.toggleSidebarCollapsed,
    isSettingsOpen: workspace.isSettingsOpen,
    settingsInitialTab: workspace.settingsInitialTab,
    inputAreaRef,
    messagesContainerRef,
    // 发送
    /** 受理 POST 是否在途：用于「POST 未返回期间禁止重复点击」。 */
    isSubmitting: sending.isSubmitting,
    /** 生成中（受理在途 或 会话运行中），界面唯一判据。 */
    isSending: computed(() => sending.isSending.value || executionControls.resending.value),
    canQueueMessage: computed(() => !!pendingQueueSessionId.value
      && (sending.isSending.value || isSessionRunning(currentActiveSession.value?.runStatus) || !!pendingQueue.snapshot.value?.entries.length)
      && !executionControls.resending.value && !executionControls.editTarget.value),
    pendingQueue,
    handleQueueMessage,
    submitPendingEdit,
    executionControls,
    pausedActions,
    pauseControl,
    backgroundTasks,
    checklist,
    subTaskProgress,
    currentAbortController: sending.currentAbortController,
    sendFailureNotice: sending.sendFailureNotice,
    dismissSendFailure: sending.dismissSendFailure,
    // 上下文事实（左上角提示卡）
    contextFacts,
    // 会话级流健康
    streamHealthState,
    /** 重试耗尽后的显式重挂入口（界面必须呈现「连接失败」并提供它）。 */
    handleReconnectStream,
    // 本地真源
    localSessions,
    localActiveId,
    localModels,
    localWorkspaces,
    localActiveWorkspaceId,
    selectedTeamId,
    /** 初始化列表（会话/工作区/模型）是否已落地：侧栏骨架屏与空态的判据。 */
    initialListsSettled,
    /** 执行绑定的唯一锁定判据：会话运行中或提交在途时锁团队 / 单 Agent / 权限档位。 */
    bindingLocked,
    // 弹窗与面板
    isWorkspaceModalOpen: workspace.isWorkspaceModalOpen,
    isTeamModalOpen,
    selectedSubSessionForDetail: subSession.selectedSubSessionForDetail,
    activeViewingSubSessionId: subSession.activeViewingSubSessionId,
    isSubPanelOpen: subSession.isSubPanelOpen,
    isSubSessionDetailOpen: subSession.isSubSessionDetailOpen,
    // 子会话
    activeViewingSubSession: subSession.activeViewingSubSession,
    availableSubSessionItems: subSession.availableSubSessionItems,
    isLoadingSubMessages: subSession.isLoadingSubMessages,
    subMessagesError: subSession.subMessagesError,
    hasMoreSubMessages: subSession.hasMoreSubMessages,
    isLoadingMoreSubMessages: subSession.isLoadingMoreSubMessages,
    subHistoryLoadError: subSession.subHistoryLoadError,
    handleLoadMoreSubSessionHistory: subSession.handleLoadMoreSubSessionHistory,
    // 配置类展示字段：真值在 userConfigStore / workspace 模块，模板直接消费（见上方 computed 说明）
    selectedModelId: workspace.selectedModelId,
    accessMode,
    envType,
    selectedAgentId,
    handleUpdateAccessMode,
    reasoningEffort,
    reasoningEffortPending,
    contextWindow,
    contextWindowPending,
    displayIsDark,
    currentActiveSession,
    displayedMessages,
    contextUsageIndicator,
    hasMessages,
    lastAssistantIndex,
    // 滚动与历史
    shouldAutoScroll,
    isNearBottom,
    isLoadingMoreHistory,
    historyLoadError,
    isLoadingCurrentSession: sessionList.isLoadingCurrentSession,
    sessionLoadError: sessionList.sessionLoadError,
    initLoadError: workspace.initLoadError,
    messageTurnMap,
    activeSubSessionTurnMap,
    activeSubSessionMessages: subSession.activeSubSessionMessages,
    activeViewingSubSessionVO: subSession.activeViewingSubSessionVO,
    canChangeWorkspace,
    // 草稿（正文 + 图片）：输入区的唯一读写通道，没有第二份真源
    draft,
    savingDraft: draft.saving,
    uploadDraftImage: draft.uploadImage,
    deleteDraftImage: draft.deleteImage,
    uploadDraftAttachment: draft.uploadAttachment,
    clearDraftAfterSend: draft.clearAfterSend,
    saveDraftNow: draft.saveNow,
    /** 新建会话请求在途：界面据此禁用「新会话」入口，避免连点建出多条草稿。 */
    creatingSession,
    switchingWorkspace,
    // 会话操作
    ensurePreviewSession,
    handleSelectSession: sessionList.handleSelectSession,
    handleSelectSidebarSession,
    searchNav: searchNavController.searchNav,
    highlightedMessageId: effectiveHighlightedMessageId,
    userMessageRevision,
    handleJumpToUserMessage,
    handleClearOutlineHighlight: clearOutlineHighlight,
    handleSelectSearchResult: (hit: Parameters<typeof searchNavController.openSearchResult>[0], query: string) => {
      clearOutlineHighlight();
      return searchNavController.openSearchResult(hit, query);
    },
    handleClearSearchMatch: searchNavController.clearSearchNav,
    handleSearchNavPrev: searchNavController.navigatePrev,
    handleSearchNavNext: searchNavController.navigateNext,
    handleNewSession: sessionList.handleNewSession,
    handleDeleteSession: sessionList.handleDeleteSession,
    handleDeleteSessions: sessionList.handleDeleteSessions,
    handleSessionsRemoved: sessionList.handleSessionsRemoved,
    handleRenameSession: sessionList.handleRenameSession,
    handleTogglePin: sessionList.handleTogglePin,
    handleExportSession,
    handleClearCurrentSession: sessionList.handleClearCurrentSession,
    handleClearSessions: sessionList.handleClearSessions,
    // 工作空间操作
    handleSelectWorkspace: workspace.handleSelectWorkspace,
    handleOpenNewWorkspace: workspace.handleOpenNewWorkspace,
    handleSaveWorkspace: workspace.handleSaveWorkspace,
    handleDeleteWorkspace: workspace.handleDeleteWorkspace,
    // 团队与配置
    handleOpenTeamModal,
    handleTeamCreated,
    handleUpdateTeam,
    handleOpenModels: workspace.handleOpenModels,
    handleOpenModelEditor: workspace.handleOpenModels,
    handleUpdateModel: workspace.handleUpdateModel,
    handleUpdateAgent,
    handleUpdateReasoningEffort,
    handleUpdateContextWindow,
    handleOpenSettings: workspace.handleOpenSettings,
    handleOpenSettingsTab: workspace.handleOpenSettingsTab,
    handleCloseSettings: workspace.handleCloseSettings,
    handleModelUpdated: workspace.handleModelUpdated,
    handleToggleTheme,
    // 发送与生命周期控制
    setBeforeSendPrepare,
    handleSendMessage,
    /** 旁路投递（行评论送审）受理后的本地对齐：转正、列表重排、当前会话回查正文。 */
    handleExternalAcceptance,
    handleCompactContext,
    /** 目标：输入区徽标只读它，写操作全部经会话级接口。 */
    activeGoal,
    handleSetGoal,
    handleClearGoal,
    /** 当前会话的手工压缩是否在途：输入区凭它显示 loading 并挡住发送。 */
    isCompacting,
    handleStopGeneration: sending.handleStopGeneration,
    browserHudActive,
    decideToolCall,
    answerChoices,
    handleSelectPrompt,
    /** 重发一条「未发送」的提问（受理被拒留下的幽灵气泡）。 */
    handleResendUnsent,
    /** 从某一轮分叉会话：新会话由后端建，成功后切过去。 */
    handleBranchSession: sessionList.handleBranchSession,
    // 历史
    handleLoadMoreHistory,
    handleRetryLoadMoreHistory,
    handleRetrySessionLoad: sessionList.handleRetrySessionLoad,
    handleRetrySubSessionMessages: subSession.handleRetrySubSessionMessages,
    handleSelectSubSessionOption: subSession.handleSelectSubSessionOption,
    // 滚动事件
    handleScrollToBottomClick,
    handleMessagesScroll,
    handleMessagesWheel,
    handleTouchStart,
    handleTouchMove,
  };
}
