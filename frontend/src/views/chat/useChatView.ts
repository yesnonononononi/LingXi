import {computed, nextTick, onBeforeUnmount, ref, type Ref, watch} from 'vue';
import {useApplicationSessionState} from './useApplicationSessionState';
import {chatApi} from '../../services/chat';
import {AgentAPI} from '../../services/agent';
import {GoalAPI, type SessionGoalVO} from '../../services/goal';
import {toSubmitMode} from '../../utils/chatCommand';
import type {
    AgentPermissionMode,
    ChatMessage,
    ChatMode,
    ChatSession,
    ModelConfig,
    SessionVO,
    ToolCallDecisionReceipt,
    WorkspaceVO
} from '../../types/chat';
import {cloneInputSchemas, type ChatInputSchema} from '../../types/chatInputSchema';
import type {AgentEvent} from '../../types/Event';
import type {ChoiceAnswersHandler, ToolDecisionHandler} from '../../types/toolDecision';
import {buildMessageTurnMap, isSessionRunning, resolveRootSessionId} from '../../utils/session';
import {useChatScroll} from './useChatScroll';
import {useChatHistory} from './useChatHistory';
import {useChatSending} from './useChatSending';
import {usePendingChatQueue} from './usePendingChatQueue';
import {useChatExecutionControls} from './useChatExecutionControls';
import {useChatOutcomeNotifications} from './useChatOutcomeNotifications';
import {createBrowserAgentHudBridge} from './browserAgentHud';
import {useBackgroundTasks} from './useBackgroundTasks';
import {useSubSessionTaskProgress} from './useSubSessionTaskProgress';
import {useChecklist} from './useChecklist';
import {useContextFacts} from '../../composables/useContextFacts';
import {acceptsChatEvent} from './chatExecutionState';
import {recordTokenAuditSnapshot, toTokenAuditNumber} from './tokenAuditStream';
import {useChatSessionList} from './useChatSessionList';
import {useChatWorkspace} from './useChatWorkspace';
import {useChatSubSession} from './useChatSubSession';
import {useSidebarSessionSelection} from './useSidebarSessionSelection';
import {StreamSessionRouter} from './streamSessionRouter';
import {SessionEventStream, type StreamHealthState} from './sessionEventStream';
import type {ChatCommand} from '../../services/dto/chat_command';
import type {DraftImageRef, SessionAttachmentRef} from '../../services/draft';
import {draftImageUrl, fetchDraftImageFile} from '../../services/draft';
import {useDraftSession} from '../../composables/useDraftSession';
import {useChatCollaboration} from '../../composables/useChatCollaboration';
import {useExecutionBindingLock} from '../../composables/useExecutionBindingLock';
import {useWorkspaceSwitch} from '../../composables/useWorkspaceSwitch';
import {useChatDraft} from '../../composables/useChatDraft';

import {useChatSessionStore} from '../../stores/chatSessionStore';
import {useUserConfigStore} from '../../stores/userConfigStore';
import {useTheme} from '../../composables/useTheme';
import {t} from '../../i18n';
import {useReasoningEffort} from '../../composables/useReasoningEffort';
import {useContextWindow} from '../../composables/useContextWindow';
import {resolveContextUsageWindow} from './contextUsagePresentation';
import {useDesktopNotification} from '../../composables/useDesktopNotification';
import {useConfirm} from '../../composables/useConfirm';
import {classifyResult, resolveUserFacingMessage} from '../../services/interceptor';

import {isPersistedSessionId, toServerId, toServerSessionId} from '../../utils/ids';
import {isOk} from '../../utils/api';
import {adoptAcceptedAttachments, toOptimisticMessageAttachment} from '../../utils/messageAttachment';

import type {ChatInputCommands} from '../../types/chatInputCommands';
import type {ProjectPagePreviewApi} from '../../types/projectPagePreview';
import type ScrollCursorLoader from '../../components/common/ScrollCursorLoader.vue';
import type ChatMessageList from '../../components/chat/ChatMessageList.vue';

/** 发送前等待 READY 的上限（毫秒）：超时就重挂一次，仍不就绪则显式报失败。 */
const SUBSCRIBE_READY_TIMEOUT_MS = 5000;

export interface ChatViewTemplateRefs {
  subSessionPanelVisible?: Readonly<Ref<boolean>>;
  inputAreaRef?: Ref<ChatInputCommands | null>;
  messagesContainerRef?: Ref<InstanceType<typeof ScrollCursorLoader> | InstanceType<typeof ChatMessageList> | any>;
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
  let disposed = false;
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
  const chatSessionStore = useChatSessionStore();
  const userConfig = useUserConfigStore();
  const { notice } = useConfirm();

  /**
   * 统一登记组件内所有 `setTimeout`，卸载时一并清理：
   * 避免路由切走后回调仍触发（改动已销毁组件的状态）。
   * 新增定时器请一律通过 scheduleTimeout 登记，不要再直接调用裸 setTimeout。
   */
  const pendingTimers = new Set<number>();
  const scheduleTimeout = (handler: () => void, delayMs: number): number => {
    const id = window.setTimeout(() => {
      pendingTimers.delete(id);
      handler();
    }, delayMs);
    pendingTimers.add(id);
    return id;
  };
  /** 取消 {@link scheduleTimeout} 登记的定时器（避免其回调在卸载后触发）。 */
  const cancelScheduledTimeout = (timerId: number): void => {
    window.clearTimeout(timerId);
    pendingTimers.delete(timerId);
  };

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
   * <p>执行绑定（团队 / 单 Agent）与发送意图就是会话行上的三个字段，写成功后以服务端
   * 回值落库为准 —— 不能只改本地，否则一旦服务端归一了取值，界面就与库里分岔。</p>
   */
  const applySessionExecutionBinding = (vo: SessionVO): void => {
    const index = localSessions.value.findIndex(item => item.id === String(vo.id));
    if (index < 0) return;
    const target = localSessions.value[index];
    target.teamId = vo.teamId ?? null;
    target.executorAgentId = vo.executorAgentId ?? null;
    target.executorAgentName = vo.executorAgentName ?? null;
    target.submitMode = vo.submitMode;
  };

  /** 当前会话：执行绑定的读派生与锁定判据都要在装配期就能取到它。 */
  const currentActiveSession = computed(
    () => localSessions.value.find(s => s.id === localActiveId.value) || null,
  );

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
  });
  /** 当前会话绑定的团队：从会话行派生（唯一真源 {@code session.team_id}），不存在本地镜像。 */
  const selectedTeamId = collaboration.selectedTeamId;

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

  /** 输入区命令面（未挂载时为 null）：草稿的正文与附件都只经它读写，不另存第二份。 */
  const inputCommands = (): ChatInputCommands | null => templateRefs?.inputAreaRef?.value ?? null;

  /**
   * 草稿正文与图片：切会话时载入，失焦/切走/关闭前写回，发送受理后清空。
   *
   * <p>没有会话时上传图片会先取一条草稿会话（{@link ensureDraftSession} 幂等）——
   * 否则「先贴图再写第一句」这条最常见路径会直接失败。</p>
   */
  const draft = useChatDraft({
    sessionId: () => localActiveId.value,
    readText: () => inputCommands()?.getInputText() ?? '',
    writeText: text => inputCommands()?.setInputText(text),
    readImages: () => inputCommands()?.getDraftImageRefs() ?? [],
    applyImages: (sessionId, images) => inputCommands()?.applyDraftImages(sessionId, images),
    resolveSessionId: async () => {
      const result = await ensureDraftSession();
      return result.ok ? result.sessionId : null;
    },
  });

  const displayIsDark = computed(() => sharedIsDark.value);

  const backgroundTasks = useBackgroundTasks(computed(() => {
    const id = currentActiveSession.value?.id;
    return id && isPersistedSessionId(id) ? String(id) : null;
  }));
  const checklist = useChecklist(backgroundTasks.sessionId);
  const pendingQueueSessionId = computed(() => {
    const session = currentActiveSession.value;
    if (!session || !isPersistedSessionId(session.id) || resolveRootSessionId(session) !== String(session.id)) return null;
    return String(session.id);
  });
  const pendingQueue = usePendingChatQueue(pendingQueueSessionId);

  // ---------- 滚动 ----------
  const messagesContainerRef = templateRefs?.messagesContainerRef ?? ref<any>(null);
  const lastKnownFirstMsgId = ref<string | null>(null);
  const lastKnownLastMsgId = ref<string | null>(null);
  const resetScrollAnchors = () => {
    lastKnownFirstMsgId.value = null;
    lastKnownLastMsgId.value = null;
  };

  const {
    isNearBottom,
    handleMessagesScroll,
    handleMessagesWheel,
    handleTouchStart,
    handleTouchMove,
    scrollToBottomForce,
    scrollToInitialAnchor,
    scrollToBottomIfAuto,
    handleScrollToBottomClick,
  } = useChatScroll({ messagesContainerRef });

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

  // ---------- 历史分页 ----------
  const {
    isLoadingMoreHistory,
    historyLoadError,
    handleLoadMoreHistory,
    handleRetryLoadMoreHistory,
    reconcileSessionAfterStream,
    invalidateReconcile,
    seedContextUsageFromTree,
  } = useChatHistory({
    currentActiveSession,
    localSessions,
    messagesContainerRef,
    scheduleTimeout,
    reconcileSubSessions: subSession.refreshViewedSubSessionHistory,
  });

  // ---------- 消息展示派生（供发送/会话模块引用，故先于它们定义） ----------
  /**
   * 左侧当前展示的消息列表（恒定锁定根会话展示，不被子会话替换）。
   *
   * <p>正文唯一来源是会话实体的 {@code messages}（由历史接口写入）。RUNNING 且最后一条不是 user 时
   * 补一个进行中骨架，避免「已发送但首个响应未到」时的空窗。</p>
   */
  const displayedMessages = computed<ChatMessage[]>(() => {
    const session = currentActiveSession.value;
    const derived = session?.messages ?? [];
    if (session?.runStatus === 'RUNNING' && derived.length > 0) {
      const last = derived[derived.length - 1];
      if (last.role === 'user') {
        return [...derived, {
          id: `running-${session.id}-${last.id ?? 'pending'}`,
          role: 'assistant',
          content: '',
          timestamp: last.timestamp ?? Date.now(),
          turnId: last.turnId,
          isThinking: true,
          isExploring: true,
          isComplete: false,
        }];
      }
    }
    return derived;
  });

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

  // ---------- 流式事件路由与渲染总线 ----------
  const streamRouter = new StreamSessionRouter({
    onScrollFollow: () => {
      scrollToBottomIfAuto();
    },
    onContextUsageUpdate: (sid, usage) => {
      chatSessionStore.setContextUsage(sid, usage);
    },
    onSubSessionDiscovered: (subVO) => {
      console.info('动态发现并挂载子代理会话:', subVO.id, subVO.name);
    },
    // 子会话终态后立刻把它的轮次摘要拉回权威状态：事件只带会话级状态，
    // 组尾工具条读的是轮次状态，不刷新就会出现「外层已完成、里面还执行中」。
    onSubSessionTerminated: (subId) => {
      void subSession.handleSubSessionTerminated(subId);
    },
    // 实时卡片建卡：收到 PROMISE 类工具调用 / 挂起事件时按 toolCallId 拉权威 ToolCallVO
    onResolveCard: (toolCallId) => chatApi.fetchToolCall(toolCallId),
    // 卡片就绪前的有界重试（安全网）：框架已保证 PREPARING→PENDING 先于挂起事件，
    // 重试只兜「事件与落库之间偶发的可见性延迟 / 乱序」
    scheduleCardRetry: (handler, delayMs) => scheduleTimeout(handler, delayMs),
    cancelCardRetry: (timerId) => cancelScheduledTimeout(timerId),
  });

  watch(currentActiveSession, (session) => {
    streamRouter.bindRootSession(session ?? null);
  }, { immediate: true });

  // ---------- 会话级实时事件流（唯一的实时通道） ----------
  /** 会话级流健康状态（供界面呈现「连接失败」并提供重挂入口）。 */
  const streamHealthState = ref<StreamHealthState>('IDLE');

  /** 终态事件：执行结束，此后该轮不再有增量。 */
  const isTerminalEvent = (type: string): boolean =>
    type === 'EXECUTION_COMPLETED' || type === 'EXECUTION_FAILED' || type === 'EXECUTION_CANCELLED';

  /** 只改执行状态、不改正文的生命周期事件（含挂起）。 */
  const isRunStatusEvent = (type: string): boolean =>
    type === 'EXECUTION_STARTED' || type === 'EXECUTION_RESUME' || type === 'EXECUTION_SUSPENDED';

  /**
   * 把执行生命周期事件写回会话的 runStatus。
   *
   * <p>「生成中」由 runStatus 驱动（受理 POST 立刻返回，等 POST 会让界面闪回可发送态）。
   * 事件按 metaData 归属根 / 子会话：只有根会话的事件改根会话状态。</p>
   */
  const applyRunStatusFromEvent = (event: AgentEvent): void => {
    const session = currentActiveSession.value;
    if (!session) return;
    const eventSessionId = event.metaData?.sessionId ? String(event.metaData.sessionId) : null;
    if (eventSessionId && eventSessionId !== String(session.id)) return;
    if (event.type === 'EXECUTION_STARTED' || event.type === 'EXECUTION_RESUME') {
      session.runStatus = 'RUNNING';
      const startedTurnId = event.metaData?.turnId ? String(event.metaData.turnId) : null;
      if (startedTurnId && session.turns?.[startedTurnId]) session.turns[startedTurnId].status = 'RUNNING';
      return;
    }
    if (event.type === 'EXECUTION_SUSPENDED') {
      session.runStatus = 'SUSPENDED';
      const suspendedTurnId = event.metaData?.turnId ? String(event.metaData.turnId) : null;
      if (suspendedTurnId && session.turns?.[suspendedTurnId]) session.turns[suspendedTurnId].status = 'WAITING';
      return;
    }
    if (isTerminalEvent(event.type)) {
      session.runStatus = 'IDLE';
    }
  };

  /**
   * 收下会话级流上的用量审计快照（`token_audit_snapshot`）。
   *
   * <p><b>为什么在 `onEvent` 里最早分流</b>：本事件不属于聊天渲染状态机（无 turnId、无正文、不进
   * streamRouter），只喂给面板的响应式存储。它放在 `acceptsChatEvent` 之前是刻意的 ——
   * 那个过滤器按 invalidatedTurnIds 判轮次归属，本事件根本没有轮次；将来过滤器若收紧成
   * 「无 turnId 即丢弃」，面板会静默失去实时性，而这里不会。</p>
   *
   * <p><b>会话归属</b>：以事件体自带的 `sessionId` 为准（后端按根会话路由，看子会话时该帧也落根流）。
   * <b>假设</b>：若后端某天不再下发 `sessionId`，则回退到「当前根会话」—— 那是此刻唯一可用的归属线索；
   * 两者都解析不出来时 {@link recordTokenAuditSnapshot} 会丢弃该帧，绝不挂到别的会话上。</p>
   *
   * @param event 会话级流上的业务事件
   * @returns 是否已消费该事件（true 表示调用方应立刻 return，不再进入聊天状态机）
   */
  const takeTokenAuditSnapshot = (event: AgentEvent): boolean => {
    if (event.type !== 'token_audit_snapshot') return false;
    const session = currentActiveSession.value;
    const fallbackRootId = session ? resolveRootSessionId(session) ?? String(session.id) : null;
    recordTokenAuditSnapshot(event, fallbackRootId);
    return true;
  };

  /**
   * 通知点击后的会话跳转入口。
   *
   * <p>{@link useChatSessionList} 在本函数更靠下的位置才创建，所以这里先留一个可变量，
   * 等它建好再回填 —— 用闭包引用会撞上 TDZ。</p>
   */
  let navigateToSession: ((sessionId: string) => void) | null = null;

  /**
   * 系统自动改名的落地委托：同样是「{@link useChatSessionList} 建好才回填」的时序，
   * 命名事件可能在列表创建之前到达（首条消息受理与回填几乎是同时发生的）。
   */
  let applyAutoSessionName: ((id: string, name: string) => void) | null = null;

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
  const browserAgentHud = createBrowserAgentHudBridge({
    onFirstBrowserTool: () => {
      if (!userConfig.browserSettings.autoOpenPanel) return;
      if (hudTargetPreview && !hudTargetPreview.open.value) {
        hudTargetPreview.openAddress();
      }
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
   * 会话级流：发送只做同步受理、不带流，正文与工具轨迹全部由这条流下发。
   *
   * <p>连接按<b>根会话</b>共享并计数：主视图与子会话抽屉可能同时看同一会话，
   * 对同一根开两条连接会让同一事件双投、正文增量双写。</p>

   */
  const sessionEventStream = new SessionEventStream({
    onBackgroundTaskChanged: (event) => {
      backgroundTasks.onTaskChanged(event);
      subTaskProgress.onTaskChanged(event);
    },
    onBackgroundTaskOutput: (event) => { backgroundTasks.onOutput(event); },
    onTerminalOutput: (event) => { streamRouter.consumeTerminalOutput(event); },
    onPendingQueueChanged: (event) => { pendingQueue.onQueueChanged(event); },
    onSessionRenamed: (event) => { applyAutoSessionName?.(event.sessionId, event.name); },
    onEvent: (event) => {
      // 用量审计快照只喂面板存储，不参与聊天状态机：命中即 return，见 takeTokenAuditSnapshot 的说明。
      if (takeTokenAuditSnapshot(event)) return;
      // 上下文事实同理：它不是本轮对话的正文，进 streamRouter 只会被当成未知事件丢掉。
      if (contextFacts.accept(event)) return;
      if (!acceptsChatEvent(currentActiveSession.value, event)) return;
      checklist.onEvent(event);
      subTaskProgress.onEvent(event);
      streamRouter.dispatch(event);
      if (isRunStatusEvent(event.type)) {
        applyRunStatusFromEvent(event);
      }
      // 终态 / 挂起是本轮不再追加的权威信号：立刻回查一次。
      // 新口径下回查把所有轮次视图逐轮 upsert（版本拦截旧帧），无需「终结才替换」的开关，
      // 因此挂起与终态走同一条路径。
      if (isTerminalEvent(event.type) || event.type === 'EXECUTION_SUSPENDED') {
        const owner = currentActiveSession.value?.id ?? null;
        if (owner) {
          // 状态监听会作废旧查询，等本轮状态变更处理完再回查，避免把自己的请求一并作废。
          void nextTick(() => {
            if (!disposed && currentActiveSession.value?.id === owner) void reconcileSessionAfterStream(String(owner));
          });
        }
      }
      outcomeNotifications.onEvent(event);
      browserAgentHud.onEvent(event);
    },

    onConnectionClosed: (sessionId) => {
      void checklist.refresh();
      subTaskProgress.refresh();
      // 掉线也可能意味着「终态事件没收到」：回读权威状态并对齐历史。
      void reconcileSessionAfterStream(sessionId);
    },
    onResubscribed: (rootSessionId) => {
      void backgroundTasks.refresh();
      void checklist.refresh();
      subTaskProgress.refresh();
      // 断线期间后端发过的事件不会补发：队列必须在这里补一次，否则被消费掉的排队消息
      // 会一直挂在面板上，直到下一次兜底轮询。
      void pendingQueue.refresh();
      // 断线期间服务端不补发：重连成功是唯一能对齐缺口的时机。
      console.info('[chat] 会话级流重连成功，回查历史对齐:', rootSessionId);
      void reconcileSessionAfterStream(rootSessionId);
    },
    onHealthChange: (_rootSessionId, state) => { streamHealthState.value = state; },
    scheduleRetry: (handler, delayMs) => scheduleTimeout(handler, delayMs),
    cancelRetry: (timerId) => cancelScheduledTimeout(timerId),
  });

  /** 确保该根会话已订阅且就绪（收到 READY）：发送前的硬前置。 */
  const ensureSubscribed = async (
    sessionId: string,
    timeoutMs = SUBSCRIBE_READY_TIMEOUT_MS,
  ): Promise<boolean> => {
    if (!isPersistedSessionId(sessionId)) return false;
    // 连接键必须是根会话 id：看子会话时若按子会话 id 另开一条，同一事件会被双投。
    // rootSessionId 为 0/null 表示自身即根（后端契约），必须解析成会话自身 id，不能把 '0' 当连接键。
    const session = currentActiveSession.value;
    const rootId = session && String(session.id) === String(sessionId)
      ? resolveRootSessionId(session) ?? String(sessionId)
      : String(sessionId);
    // 「发送前确保连接在」是使用前提、不是新增使用者：走 ensure（不计数）。
    // 这里若用 acquire，引用计数会随发送次数单调增长，切走会话时归不了零 → 连接永远释放不掉。
    sessionEventStream.ensure(rootId);
    // 就绪等待必须带上根会话 id：多会话并存时没有「当前连接」，按最近插入的那条解析会等错连接。
    return sessionEventStream.waitUntilReady(rootId, timeoutMs);
  };

  /** 连接失败时的重挂入口（界面显式按钮）。 */
  const handleReconnectStream = (): void => {
    sessionEventStream.reconnect();
  };

  // ---------- 发送（同步受理，不读 SSE） ----------
  let hasOptimisticSend = false;
  const preparingSend = ref(false);
  const sending = useChatSending({
    currentActiveSession,
    ensureSubscribed,
    reconnectStream: handleReconnectStream,
    reconcileSessionAfterStream: (sessionId) =>
      reconcileSessionAfterStream(sessionId),
    // 发送链路只接强制贴底：条件吸底留给流式增量的 onScrollFollow。
    scrollToBottomForce,
    // 受理被拒时必须回读权威 runStatus：受理失败后本地无从得知真实状态，
    // 不回读就会让界面停留在错误的执行态（卡在「生成中」或误显示空闲）。
    onSendFailure: (sessionId) => {
      // 受理被拒 ⇒ 本地那条乐观气泡后端并不存在（没进 transcript、也没进模型上下文），
      // 必须打上「未发送」，否则界面会把一条幽灵呈现成已发送。
      if (hasOptimisticSend && String(currentActiveSession.value?.id) === sessionId) {
        streamRouter.markUserMessageUnsent();
      }
      if (isPersistedSessionId(sessionId)) {
        void reconcileSessionAfterStream(sessionId);
      }
    },
  });

  /**
   * 订阅生命周期：进入会话就挂上流。
   *
   * <p>新模型下流跟页面走，完成 / 失败 / 停止都<b>不</b>关流（只改执行状态），
   * 所以这里不再有「挂起才订阅」的条件。切走时释放引用，计数归零才 abort。</p>
   */
  watch(
    () => {
      const session = currentActiveSession.value;
      if (!session || !isPersistedSessionId(session.id)) return null;
      // 根会话 id：看子会话抽屉时也订阅到同一个根，避免同一事件双投。
      // rootSessionId 为 0/null 表示自身即根，解析结果即会话自身 id。
      return resolveRootSessionId(session);
    },
    (rootId, previousRootId) => {
      if (previousRootId && previousRootId !== rootId) {
        sessionEventStream.release(previousRootId);
      }
      if (!rootId) return;
      sessionEventStream.acquire(rootId);
      // 「进入会话」回查：无条件执行。用户切走时执行仍在跑、跑完时没人收终态事件，
      // 这里是对齐这类场景的唯一入口，不能只在「检测到掉线」时才做。
      invalidateReconcile();
      void reconcileSessionAfterStream(rootId);
    },
    { immediate: true },
  );

  /**
   * 执行状态变化：作废在途回查响应（它们属于旧状态的世界），并在转终态时对齐一次。
   */
  watch(
    () => currentActiveSession.value?.runStatus,
    (status, previous) => {
      if (status === previous) return;
      invalidateReconcile();
      if (!isSessionRunning(String(status))) {
        browserAgentHud.release();
        const owner = currentActiveSession.value?.id ?? null;
        if (owner) {
          void reconcileSessionAfterStream(String(owner));
        }
      }
    },
  );

  /**
   * 把输入区的界面事件翻译成请求命令。
   *
   * <p>界面层不知道 sessionId/workspaceId 这些上下文，由这里补齐；团队身份走会话绑定，
   * 不作为请求参数下发。</p>
   */
  const buildCommand = (
    input: string,
    mode: ChatMode,
    draftImageIds: string[],
    attachmentIds: string[] = [],
    inputSchemas: ChatInputSchema[] = [],
  ): ChatCommand => {
    return {
      input,
      sessionId: toServerSessionId(localActiveId.value),
      workDir: '',
      workspaceId: toServerId(localActiveWorkspaceId.value),
      mode: toSubmitMode(mode),
      draftImageIds,
      attachmentIds,
      inputSchemas: inputSchemas.length ? inputSchemas : undefined,
    };
  };

  const executionControls = useChatExecutionControls({
    session: currentActiveSession,
    isSubmitting: computed(() => sending.isSubmitting.value),
    ensureSubscribed,
    reconcile: reconcileSessionAfterStream,
    buildCommand: text => buildCommand(text, 'auto', []),
    onResendAccepted: session => {
      if (currentActiveSession.value?.id !== session.id) return;
      invalidateReconcile();
      streamRouter.bindRootSession(null);
      streamRouter.bindRootSession(session);
    },
  });

  /**
   * 暂停态输入区的恢复动作条：会话挂起且无待审批卡片时注入输入区。
   *
   * <p>展示判据与「恢复执行」共用 executionControls 的同一份判定，不在这里另写一遍。</p>
   */
  const pausedActions = computed(() => executionControls.paused.value
    ? { resuming: executionControls.isResuming.value, resume: executionControls.resume }
    : null);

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
      throw new Error('请先在左侧选择或创建项目工作空间，再保存设计原型或使用 AI 协同');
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
   * 为设计画布按需绑定已持久化会话（要求已选定工作空间，否则只提示不创建空会话）。
   *
   * <p>{@code titleSeed} 仅为满足面板回调签名保留：会话名由后端草稿会话决定，
   * 前端不再自己起名（起名等于造一份与后端不一致的实体）。</p>
   */
  const ensureDesignSession = async (_titleSeed?: string): Promise<string> => {
    const session = await ensureBoundSession({ requireWorkspace: true });
    return String(session.id);
  };

  /**
   * 撤掉一条本地乐观提问。
   *
   * <p>两个入口都需要它：受理回执是「待发送」（正文由队列接口呈现），
   * 以及用户取消后命令根本没发出去（正文在服务端不存在）。</p>
   */
  const dropOptimisticMessage = (session: ChatSession, message: ChatMessage): void => {
    const index = session.messages.findIndex(item => item.id === message.id);
    if (index >= 0) session.messages.splice(index, 1);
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

  const handleSendMessage = async (
    text: string,
    mode: ChatMode,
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
      hasOptimisticSend = !!optimistic;
      // 「用户刚发了消息」是明确意图，必须在这里贴底：乐观气泡是原地 push，messages 数组引用不变，
      // 下面那段 watch(displayedMessages) 收不到这次变化（它连「最后一条是 user」都判断不到）。
      // 在发送动作上强制贴底，顺带把 shouldAutoScroll 打开，后续运行骨架与流式增量才会继续跟随。
      if (optimistic) scrollToBottomForce();

      // 2. 同步受理：先等该根会话订阅就绪（READY），再 POST /a/completion/commands。
      //    受理返回的 sessionId / turnId 是权威值，后续事件与历史都按 turnId 对齐。
      //    预期入队时这一步只做短等待（见 useChatSending.QUEUE_READY_TIMEOUT_MS）。
      const command = buildCommand(
        text,
        mode,
        draftImages.map(image => image.id),
        uploadedAttachments.map(item => item.id),
        submittedSchemas,
      );
      command.sessionId = session.id;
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
      hasOptimisticSend = false;
      preparingSend.value = false;
    }
  };

  /**
   * 会话忙时把消息存入后端待发送队列。
   *
   * <p>图片只交草稿图片 id（{@code draftImageIds}）：字节已经落在会话草稿里，
   * 后端入队时按 id 取，前端不再重传一遍。</p>
   */
  const handleQueueMessage = (text: string, mode: ChatMode,
                              agentId: string | number | null | undefined,
                              images: DraftImageRef[],
                              attachments: SessionAttachmentRef[] = [],
                              inputSchemas: ChatInputSchema[] = []) =>
    handleSendMessage(text, mode, null, agentId, images ?? [], attachments ?? [], inputSchemas ?? [], true);

  /**
   * 编辑态提交：把输入框内容原位写回队列里的那一条（`PUT`）。
   *
   * <p>执行体与计划模式按「现在发一条新消息」的同一口径取当前会话的绑定（
   * 会话 {@code executor_agent_id} 与本次 {@code mode}），否则编辑期间换了执行体，队列里那条仍按旧身份派发
   * —— 界面上写着 A，实际跑的是 B。模型不在请求里：本轮用哪个模型由服务端记录解析。</p>
   *
   * <p>新增图片仍要按文件下发（队列接口收 multipart 文件），所以这里把草稿图片的字节取回来
   * 再交出去：草稿是这批图的权威来源，不另存本地 File。</p>
   */
  const submitPendingEdit = async (pendingId: string, text: string, mode: ChatMode,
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
      mode,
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
    await handleSendMessage(text, 'auto');
  };

  /**
   * 用决策回执携带的权威 VO 就地更新卡片（根会话 + 子会话）。
   *
   * <p>请求失败时**不得**走到这里：卡片状态一律以回执与后续 v3 事件为准，绝不擅自改写业务状态。</p>
   */
  const applyCardReceipt = (receipt: ToolCallDecisionReceipt): void => {
    const updated = receipt?.toolCall;
    if (!updated || updated.id == null) return;
    const updatedId = String(updated.id);
    for (const session of localSessions.value) {
      for (const target of [session, ...(session.subSessions || [])]) {
        for (const message of target.messages || []) {
          if (!message.promptCards?.length) continue;
          const idx = message.promptCards.findIndex(card => String(card.id) === updatedId);
          if (idx >= 0) message.promptCards[idx] = updated;
        }
      }
    }
  };

  /**
   * 卡片决策提交（人工在环唯一入口）。
   *
   * <p>统一走 {@link chatApi.decideToolCall} → {@code ToolCallAPI.decide}（幂等 commandId +
   * expectedVersion 冲突判定）；成功后用回执携带的权威 VO 更新卡片，失败则把异常抛回卡片组件
   * 展示错误（不在此吞掉，也不改卡片业务状态）。由 ChatView 通过 {@link DECIDE_TOOL_CALL_KEY} 注入。</p>
   */
  const decideToolCall: ToolDecisionHandler = async (payload) => {
    const receipt = await chatApi.decideToolCall(
      payload.conversationId,
      payload.toolCallId,
      payload.action,
      payload.text ?? '',
      payload.expectedVersion ?? null
    );
    applyCardReceipt(receipt);
    return receipt;
  };

  const answerChoices: ChoiceAnswersHandler = async (payload) => {
    const receipt = await chatApi.answerChoices(payload);
    for (const toolCall of receipt.toolCalls) {
      applyCardReceipt({ ...receipt, decision: 'ANSWERED', toolCall });
    }
    return receipt;
  };

  // ---------- 会话列表 ----------
  const sessionList = useChatSessionList({
    localSessions,
    localActiveId,
    currentActiveSession,
    displayedMessages,
    localActiveWorkspaceId,
    beforeSwitchSession: () => {
      sending.abortInFlight();
      subSession.resetSubSessionView();
      // 切走即作废在途回查响应：它们属于上一个会话的世界，写回来就是串会话。
      invalidateReconcile();
    },
    // 「当前会话是否正在生成」用 isSending（受理在途 或 会话运行中）。
    isGenerating: () => sending.isSending.value,
    scrollToBottomForce,
    scrollToInitialAnchor,
    seedContextUsageFromTree,
    resetScrollAnchors,
    onNewSession: () => { subSession.resetSubSessionView(); },
    ensureDraftSession,
    switchWorkspaceTo,
    syncWorkspaceId,
    creating: creatingSession,
  });

  // 会话列表就绪后回填通知跳转入口：用户点通知 → 切到产生该通知的会话
  navigateToSession = (sessionId: string) => { void sessionList.handleSelectSession(sessionId); };
  // 自动改名同理：事件流先于列表创建，回填后即可把模型起好的名字落到本地那一条。
  applyAutoSessionName = (id: string, name: string) => { sessionList.applySessionRenamed(id, name); };

  const handleSelectSidebarSession = useSidebarSessionSelection({
    sessions: localSessions,
    activeId: localActiveId,
    selectSession: sessionList.handleSelectSession,
    selectSubSession: subSession.handleSelectSubSessionOption,
    closeSubPanel: () => { subSession.isSubPanelOpen.value = false; },
  });


  // ---------- 展示层派生（续） ----------
  /** 上下文用量指示器数据（输入框模型选择器左侧展示）。phase/band 供「压缩中」标签按档位消费。 */
  const contextUsageIndicator = computed<{
    usedTokens: number;
    maxTokens: number | null;
    ratio: number | null;
    phase?: string;
    band?: string;
  }>(() => {
    const session = currentActiveSession.value;
    const usage = session ? chatSessionStore.getContextUsage(session.id) : null;
    // 缺一律走「暂无统计」而非 0：存储层刻意保留 null 表示未采集，视图层抹平会让「未采集」显示成「0」。
    const usedTokens = usage?.tokenCount ?? session?.contextTokenCount ?? 0;
    // 分母只认上下文窗口，第三级 userConfig.maxTokens 是「输出上限」，语义不同（详见报告 BE-7）。
    const maxTokens = usage?.maxTokens ?? session?.contextMaxTokens ?? null;
    const ratio = usage?.ratio ?? (maxTokens && maxTokens > 0 ? usedTokens / maxTokens : (session?.contextRatio ?? null));
    return resolveContextUsageWindow(
      { usedTokens, maxTokens, ratio, phase: usage?.phase, band: usage?.band },
      // 吃当前档位的输入预算：换档位后框架下一次用量上报前，环的分母与占比已经按新窗口算。
      userConfig.contextWindowTokens,
    );
  });

  const lastAssistantIndex = computed(() => {
    const msgs = displayedMessages.value;
    if (!msgs || msgs.length === 0) return -1;
    for (let i = msgs.length - 1; i >= 0; i--) {
      if (msgs[i].role === 'assistant') return i;
    }
    return -1;
  });

  /**
   * 消息 → 所属回答组的映射（主会话渲染用）。
   *
   * <p>每条消息按 turnId 从会话轮次表（{@link ChatSession.turns}）解析权威摘要，供气泡工具条
   * 展示 token / 模型 / 耗时 / 状态；同时标出「这条消息是不是它所在组的最后一条」。</p>
   */
  const messageTurnMap = computed(() =>
    buildMessageTurnMap(displayedMessages.value, currentActiveSession.value?.turns),
  );

  /** 对外透传团队委派子会话面板。 */
  const activeSubSessionTurnMap = subSession.activeSubSessionTurnMap;

  const hasMessages = computed(() => !!displayedMessages.value?.length || sessionList.isLoadingCurrentSession.value);

  /**
   * 切换项目目录按钮只在「还没落库消息」的会话里出现。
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

  // 消息数组变化时的滚动跟随（触顶前置插入不滚到底）。
  //
  // 注意这条 watch 只能覆盖「数组被整体替换」的情形：displayedMessages 在无运行骨架时直接返回
  // session.messages 本体，乐观提问用 push 原地追加，引用不变 ⇒ 这里一次都不会触发。
  // 所以「用户发消息后必须贴底」由发送链路自己调 scrollToBottomForce() 负责，
  // 下面 role === 'user' 那一支只兜历史/对账这类整体替换进来的提问。
  watch(displayedMessages, (newMsgs) => {
    if (isLoadingMoreHistory.value) return;
    if (!newMsgs || newMsgs.length === 0) return;

    const firstId = newMsgs[0]?.id;
    const lastId = newMsgs[newMsgs.length - 1]?.id;

    // 如果最后一条消息没有改变，但第一条消息改变了，说明是触顶拉取历史消息前置插入，绝对不滚到底部
    if (lastKnownLastMsgId.value && lastId === lastKnownLastMsgId.value && firstId !== lastKnownFirstMsgId.value) {
      lastKnownFirstMsgId.value = firstId;
      return;
    }

    const isNewMessageAdded = lastKnownLastMsgId.value !== lastId;
    lastKnownFirstMsgId.value = firstId;
    lastKnownLastMsgId.value = lastId;

    // 新增了一条消息（如用户刚发出的新消息），强制滚动
    if (isNewMessageAdded && newMsgs[newMsgs.length - 1]?.role === 'user') {
      scrollToBottomForce();
    } else {
      scrollToBottomIfAuto();
    }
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

  /** 发送意图（界面模式）由会话的 {@code submit_mode} 派生：切会话自然跟随，无需复位。 */
  const chatMode = collaboration.binding.displayChatMode;
  /** 切换发送意图：写会话列，不上锁（本轮已固化的意图不受影响）。 */
  const handleUpdateMode = async (mode: ChatMode): Promise<void> => {
    await collaboration.binding.saveSubmitMode(mode);
  };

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

  // ---------- 组件销毁清理 ----------
  onBeforeUnmount(() => {
    disposed = true;
    // 先作废在途回查，再断流：否则卸载后到达的响应仍会写回已销毁的状态。
    invalidateReconcile();
    sessionEventStream.close();
    streamRouter.flushAll();
    streamRouter.dispose();
    browserAgentHud.dispose();
    sending.abortInFlight();
    pendingTimers.forEach(id => window.clearTimeout(id));
    pendingTimers.clear();
  });

  /**
   * 配置类展示字段必须是 computed，不能在 setup 里直接读一次值。
   *
   * <p>Pinia setup store 的 ref 只在**响应式上下文**（模板 / computed / watch）里读取才建立依赖；
   * 在 setup 顶层直接读拿到的是**取值快照**，而配置是挂载后才异步载入的 —— 直接读会把
   * 「载入前」的 null 永久固化。症状：界面按死值为空渲染，数据早已到位却看不见。</p>
   */
  const selectedAgentId = collaboration.selectedAgentId;
  // 审批档位是全局设置：展示值读 userConfigStore（与安全中心同一处真源），不随会话变化
  const accessMode = computed<AgentPermissionMode>(() => userConfig.permissionMode);
  // 档位含义随执行环境变化，输入区徽标必须一起拿到（同样不能读成取值快照）
  const envType = computed(() => userConfig.envType);

  /**
   * 输入区权限上拉框切档。
   *
   * <p>写的是全局设置 {@code user_configs.permission_mode}：同一个值管全部会话，包括以后新建的；
   * 乐观更新与失败回滚由 store 负责，界面不会停在一个没落库的档位上。</p>
   */
  const handleUpdateAccessMode = async (mode: AgentPermissionMode): Promise<void> => {
    await userConfig.patch('permissionMode', mode, {permissionMode: mode});
  };

  /**
   * 手工压缩在途的会话 id（null = 没有压缩在跑）。
   *
   * <p>按会话记录而不是布尔值：压缩是几十秒级的模型调用，期间用户完全可能切到别的会话，
   * 布尔值会把「别的会话在压」显示成「当前会话在压」，还会让当前会话的输入被莫名禁用。</p>
   */
  const compactingSessionId = ref<string | number | null>(null);
  const isCompacting = computed(() => compactingSessionId.value != null
    && String(compactingSessionId.value) === String(currentActiveSession.value?.id ?? ''));

  /**
   * 手工压缩当前会话上下文（输入栏 `/compact`）。
   *
   * <p><b>为什么把回执直接写进响应式存储</b>：后端返回的就是「最新用量 + 重算后的审计」。
   * 等 SSE 推送会有一段空窗（面板看着还是压缩前那份），而压缩是用户显式动作，
   * 没有即时反馈等于让他怀疑按钮没生效。</p>
   *
   * <p><b>为什么要占住一个在途标记</b>：压缩不是瞬时的，没有 loading 的话用户只会反复点，
   * 而后端第二次必然以「会话在执行中」或「用量不足 20%」拒绝 —— 看着像功能坏了。
   * 同一时刻只放一次压缩过去，重入直接忽略。</p>
   *
   * <p>失败一律以异常/错误文案返回给用户：不静默、不乐观改写本地状态 ——
   * 后端拒绝的理由（用量不足 20%、会话在执行中、没有可压缩的执行）只有它知道。</p>
   */
  const handleCompactContext = async (): Promise<void> => {
    const session = currentActiveSession.value;
    if (!session?.id) {
      void notice(t('chat.compact.noSession'));
      return;
    }
    if (isSessionRunning(session.runStatus)) {
      void notice(t('chat.compact.busy'));
      return;
    }
    if (compactingSessionId.value != null) return;
    const sessionId = session.id;
    compactingSessionId.value = sessionId;
    try {
      const result = await AgentAPI.compactContext(sessionId);
      // 拒绝理由只有后端知道（用量不足 20%、会话在执行中、快照已回收）。
      // 必须转成带 rawMessage 的 ApiError：包装成普通 Error 会让 resolveUserFacingMessage
      // 把它当成未知异常，退回「压缩失败」，用户永远看不到真实原因。
      if (!result) throw new Error(t('chat.compact.failed'));
      const refusal = classifyResult(result);
      if (refusal) throw refusal;
      const data = result.data;
      if (data?.audit) recordTokenAuditSnapshot(data.audit, session.id);
      const tokenCount = toTokenAuditNumber(data?.tokensAfter);
      const maxTokens = toTokenAuditNumber(data?.audit?.liveMaxTokens) ?? session.contextMaxTokens ?? null;
      if (typeof tokenCount === 'number') {
        chatSessionStore.setContextUsage(session.id, {
          phase: 'SQUEEZE_COMPLETED',
          band: 'SUMMARY',
          tokenCount,
          maxTokens: maxTokens ?? undefined,
          ratio: maxTokens && maxTokens > 0 ? tokenCount / maxTokens : undefined,
        });
      }
      if (data?.compacted === false) {
        // 拒绝也可能带着后端刚量到的真实用量：界面环若停在旧数字，用户会反复点同一个按钮、
        // 每次都得到同一句拒绝。只纠正用量，绝不标成「已压缩」（phase=UPDATE 是纯遥测）。
        const measuredTokens = toTokenAuditNumber(data.tokensBefore);
        const measuredMax = toTokenAuditNumber(data.maxTokens) ?? session.contextMaxTokens ?? null;
        const measuredRatio = typeof data.ratio === 'number'
          ? data.ratio
          : measuredTokens !== null && measuredMax ? measuredTokens / measuredMax : undefined;
        if (measuredTokens !== null) {
          chatSessionStore.setContextUsage(session.id, {
            phase: 'UPDATE',
            tokenCount: measuredTokens,
            maxTokens: measuredMax ?? undefined,
            ratio: measuredRatio,
          });
        }
        void notice(data.message || t('chat.compact.skipped'));
      }
    } catch (err) {
      void notice(resolveUserFacingMessage(err, t('chat.compact.failed')));
    } finally {
      // 只清自己那一份：期间用户切会话并压了另一个，不能把对方的标记抹掉。
      if (String(compactingSessionId.value) === String(sessionId)) compactingSessionId.value = null;
    }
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
    chatMode,
    handleUpdateMode,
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
    ensureDesignSession,
    handleSelectSession: sessionList.handleSelectSession,
    handleSelectSidebarSession,
    handleNewSession: sessionList.handleNewSession,
    handleDeleteSession: sessionList.handleDeleteSession,
    handleDeleteSessions: sessionList.handleDeleteSessions,
    handleSessionsRemoved: sessionList.handleSessionsRemoved,
    handleRenameSession: sessionList.handleRenameSession,
    handleTogglePin: sessionList.handleTogglePin,
    handleExportSession: sessionList.handleExportSession,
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
