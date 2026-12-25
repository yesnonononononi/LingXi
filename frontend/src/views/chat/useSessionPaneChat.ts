import {computed, nextTick, onBeforeUnmount, ref, watch, type Ref} from 'vue';
import {chatApi} from '../../services/chat';
import type {ChatMessage, ChatSession, SessionVO, ToolCallDecisionReceipt} from '../../types/chat';
import type {AgentEvent} from '../../types/Event';
import type {ChoiceAnswersHandler, ToolDecisionHandler} from '../../types/toolDecision';
import type {ChatCommand} from '../../services/dto/chat_command';
import {cloneInputSchemas, type ChatInputSchema} from '../../types/chatInputSchema';
import type {DraftImageRef, SessionAttachmentRef} from '../../services/draft';
import {draftImageUrl} from '../../services/draft';
import type {ChatInputCommands} from '../../types/chatInputCommands';
import {buildMessageTurnMap, isSessionRunning} from '../../utils/session';
import {toSubSessionItems} from '../../utils/subSessionItems';
import type {SubSessionItem} from '../../components/chat/SubAgentSidePanel.vue';
import {isPersistedSessionId, toServerId, toServerSessionId} from '../../utils/ids';
import {adoptAcceptedAttachments, toOptimisticMessageAttachment} from '../../utils/messageAttachment';
import {useChatDraft} from '../../composables/useChatDraft';
import {toast} from '../../composables/useToast';
import {useChatHistory} from './useChatHistory';
import {useChatScroll} from './useChatScroll';
import {useChatSending} from './useChatSending';
import {useChatExecutionControls} from './useChatExecutionControls';
import {useBackgroundTasks} from './useBackgroundTasks';
import {useChecklist} from './useChecklist';
import {StreamSessionRouter} from './streamSessionRouter';
import {SessionEventStream, type StreamHealthState} from './sessionEventStream';
import {acceptsChatEvent} from './chatExecutionState';
import {useChatSessionStore} from '../../stores/chatSessionStore';
import {useUserConfigStore} from '../../stores/userConfigStore';
import {resolveContextUsageWindow} from './contextUsagePresentation';
import {t} from '../../i18n';

/** 发送前等待 READY 的上限（毫秒），与主会话同口径。 */
const SUBSCRIBE_READY_TIMEOUT_MS = 5000;

export interface SessionPaneChatOptions {
  /** 消息容器引用（滚动跟随与分页补偿都要它）。 */
  messagesContainerRef: Ref<any>;
  /** 输入区命令面（草稿的正文与附件只经它读写，不另存第二份）。 */
  inputCommands: () => ChatInputCommands | null;
}

/**
 * 单会话面板的组合式内核：**一条会话 + 它自己的事件流 + 它自己的输入区**。
 *
 * <p>两个消费方共用这一份实现：侧栏对话（{@code useSideChat}）与会话拆分分屏
 * （{@code ChatSplitPane}）。两者的差别只在「这条会话从哪来」——侧栏是自己新建的旁路会话，
 * 分屏是会话列表里已有的会话；一旦会话在手，事件流、历史对账、发送与卡片决策的规则完全相同，
 * 抄第二份等于让两处各演化一套。</p>
 *
 * <p><b>为什么流与路由器必须各建一份</b>：{@link SessionEventStream} 是「根会话 id → 连接」的管理器，
 * 面板各自持有一份实例才互不接管；{@link StreamSessionRouter} 只绑一条根会话，共用会让两个面板抢同一个
 * reducer。{@code reconnect()} 会重连本实例的全部连接，同样不能共用。</p>
 *
 * <p><b>为什么只放一条会话在 {@code localSessions}</b>：{@link useChatHistory} 的入参契约是
 * 「会话数组 + 当前会话」，它的回查按 id 找目标、找不到才新建。只放当前这一条，历史分页、
 * 轮次视图 upsert、失败轮补气泡这些规则就与主会话完全同一份实现，不必抄第二遍。</p>
 */
export function useSessionPaneChat(options: SessionPaneChatOptions) {
  const {messagesContainerRef, inputCommands} = options;
  const chatSessionStore = useChatSessionStore();
  const userConfig = useUserConfigStore();

  let disposed = false;
  const pendingTimers = new Set<number>();
  const scheduleTimeout = (handler: () => void, delayMs: number): number => {
    const id = window.setTimeout(() => {
      pendingTimers.delete(id);
      handler();
    }, delayMs);
    pendingTimers.add(id);
    return id;
  };
  const cancelScheduledTimeout = (timerId: number): void => {
    window.clearTimeout(timerId);
    pendingTimers.delete(timerId);
  };

  // ---------- 会话状态（面板内只放一条会话） ----------
  const localSessions = ref<ChatSession[]>([]);
  const activeId = ref<string | null>(null);
  const current = computed<ChatSession | null>(
    () => localSessions.value.find(session => session.id === activeId.value) ?? null,
  );
  const messages = computed<ChatMessage[]>(() => current.value?.messages ?? []);
  /**
   * 面板展示的消息列表。
   *
   * <p>正文唯一来源仍是会话实体的 `messages`；RUNNING 且最后一条是 user 时补一个进行中骨架，
   * 避免「已发送但首个响应未到」的空窗（与主视图同一口径）。</p>
   */
  const displayedMessages = computed<ChatMessage[]>(() => {
    const session = current.value;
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
  const messageTurnMap = computed(() => buildMessageTurnMap(displayedMessages.value, current.value?.turns));
  const lastAssistantIndex = computed(() => {
    const list = displayedMessages.value;
    for (let index = list.length - 1; index >= 0; index--) {
      if (list[index].role === 'assistant') return index;
    }
    return -1;
  });
  /** 上下文用量指示器：与主视图同口径（存储层优先，回落会话快照），分母按当前档位的窗口算。 */
  const contextUsage = computed(() => {
    const session = current.value;
    if (!session) return null;
    const usage = chatSessionStore.getContextUsage(session.id);
    const usedTokens = usage?.tokenCount ?? session.contextTokenCount ?? 0;
    const maxTokens = usage?.maxTokens ?? session.contextMaxTokens ?? null;
    const ratio = usage?.ratio ?? (maxTokens && maxTokens > 0 ? usedTokens / maxTokens : (session.contextRatio ?? null));
    return resolveContextUsageWindow(
      {usedTokens, maxTokens, ratio, phase: usage?.phase, band: usage?.band},
      userConfig.contextWindowTokens,
    );
  });

  /** 会话详情的载入态：面板据此区分「还没到」与「确实没有消息」。 */
  const loading = ref(false);
  const loadError = ref('');

  // ---------- 任务进度（与主视图同一组数据源：后台任务 / 清单 / 团队协作） ----------
  /**
   * 后台任务数据源。
   *
   * <p>面板内这条会话就是根，按自身 id 订阅；未落库的 id 不发请求（与主视图同上一个口径）。</p>
   */
  const backgroundTasks = useBackgroundTasks(computed(() => {
    const session = current.value;
    return session && isPersistedSessionId(String(session.id)) ? String(session.id) : null;
  }));
  /** 清单数据源：会话键直接沿用后台任务那个 computed，两个胶囊看的是同一个会话。 */
  const checklist = useChecklist(backgroundTasks.sessionId);
  /** 团队协作胶囊成员：与主会话同一份派生实现（见 {@link toSubSessionItems}）。 */
  const subAgents = computed<SubSessionItem[]>(() => toSubSessionItems(current.value));
  /** 本轮是否执行中：清单胶囊据此区分「进行中」与「已收口」。 */
  const executing = computed<boolean>(() => current.value?.runStatus === 'RUNNING');

  /**
   * 草稿正文与图片：与主视图同一实现。
   *
   * <p>面板内是正式会话，草稿就存在它自己的 session 草稿里；四个保存时机（切会话前、失焦、
   * 窗口关闭前、发送受理后清空）全部由这个组合式负责，面板只提供读写桥。</p>
   */
  const draft = useChatDraft({
    sessionId: () => current.value?.id ?? null,
    readText: () => inputCommands()?.getInputText() ?? '',
    writeText: text => inputCommands()?.setInputText(text),
    readImages: () => inputCommands()?.getDraftImageRefs() ?? [],
    applyImages: (sessionId, images) => inputCommands()?.applyDraftImages(sessionId, images),
  });

  // ---------- 滚动 ----------
  const {
    shouldAutoScroll,
    isNearBottom,
    handleMessagesScroll,
    handleMessagesWheel,
    handleTouchStart,
    handleTouchMove,
    scrollToBottomForce,
    scrollToInitialAnchor,
    scrollToBottomIfAuto,
    handleScrollToBottomClick,
  } = useChatScroll({messagesContainerRef});

  // ---------- 历史分页与回查 ----------
  const {
    isLoadingMoreHistory,
    historyLoadError,
    handleLoadMoreHistory,
    handleRetryLoadMoreHistory,
    reconcileSessionAfterStream,
    invalidateReconcile,
  } = useChatHistory({
    currentActiveSession: current,
    localSessions,
    messagesContainerRef,
    scheduleTimeout,
  });

  // ---------- 事件路由与流 ----------
  const streamHealthState = ref<StreamHealthState>('IDLE');
  const streamRouter = new StreamSessionRouter({
    onScrollFollow: () => scrollToBottomIfAuto(),
    onContextUsageUpdate: (sessionId, usage) => chatSessionStore.setContextUsage(sessionId, usage),
    onResolveCard: toolCallId => chatApi.fetchToolCall(toolCallId),
    scheduleCardRetry: (handler, delayMs) => scheduleTimeout(handler, delayMs),
    cancelCardRetry: timerId => cancelScheduledTimeout(timerId),
  });

  watch(current, session => streamRouter.bindRootSession(session ?? null), {immediate: true});

  const isTerminalEvent = (type: string): boolean =>
    type === 'EXECUTION_COMPLETED' || type === 'EXECUTION_FAILED' || type === 'EXECUTION_CANCELLED';
  const isRunStatusEvent = (type: string): boolean =>
    type === 'EXECUTION_STARTED' || type === 'EXECUTION_RESUME' || type === 'EXECUTION_SUSPENDED';

  /**
   * 执行状态写回。
   *
   * <p>面板内会话自成一桶，事件体的 {@code sessionId} 只可能是它自己：仍然按 id 比对，
   * 是为了不把「属于别的会话的帧」误记成本面板的运行态（共用流时这是唯一的防线）。</p>
   */
  const applyRunStatusFromEvent = (event: AgentEvent): void => {
    const session = current.value;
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

  const sessionEventStream = new SessionEventStream({
    onBackgroundTaskChanged: (event) => { backgroundTasks.onTaskChanged(event); },
    onBackgroundTaskOutput: (event) => { backgroundTasks.onOutput(event); },
    onTerminalOutput: (event) => { streamRouter.consumeTerminalOutput(event); },
    onSessionRenamed: (event) => {
      // 侧栏改名 / 模型回填命名：标题只认库里的事实，本面板自己那份会话实体跟着改。
      const session = current.value;
      if (session && String(session.id) === String(event.sessionId)) session.title = event.name;
    },
    onEvent: (event) => {
      if (!acceptsChatEvent(current.value, event)) return;
      checklist.onEvent(event);
      streamRouter.dispatch(event);
      // 终态也要落回 runStatus：只等回查的 HTTP 会让「停止生成」多挂一拍，
      // 回查失败时更是永远挂着（主视图同一口径）。
      if (isRunStatusEvent(event.type) || isTerminalEvent(event.type)) applyRunStatusFromEvent(event);
      // 终态 / 挂起是本轮不再追加的权威信号：回查一次把落库结果对齐回来。
      if (isTerminalEvent(event.type) || event.type === 'EXECUTION_SUSPENDED') {
        const owner = current.value?.id ?? null;
        if (owner) {
          void nextTick(() => {
            if (!disposed && current.value?.id === owner) void reconcileSessionAfterStream(String(owner));
          });
        }
      }
    },
    onConnectionClosed: (sessionId) => {
      void backgroundTasks.refresh();
      void checklist.refresh();
      void reconcileSessionAfterStream(sessionId);
    },
    onResubscribed: (sessionId) => {
      // 断线期间后端不补发事件：重连成功是唯一能对齐缺口的时机。
      void backgroundTasks.refresh();
      void checklist.refresh();
      void reconcileSessionAfterStream(sessionId);
    },
    onHealthChange: (_sessionId, state) => { streamHealthState.value = state; },
    scheduleRetry: (handler, delayMs) => scheduleTimeout(handler, delayMs),
    cancelRetry: timerId => cancelScheduledTimeout(timerId),
  });

  /** 发送前的硬前置：连接在且收到 READY。 */
  const ensureSubscribed = async (sessionId: string): Promise<boolean> => {
    if (!isPersistedSessionId(sessionId)) return false;
    sessionEventStream.ensure(sessionId);
    return sessionEventStream.waitUntilReady(sessionId, SUBSCRIBE_READY_TIMEOUT_MS);
  };

  const reconnectStream = (): void => { sessionEventStream.reconnect(); };

  /** 订阅生命周期：换会话时释放旧连接（计数归零才真正 abort）。 */
  watch(
    () => current.value?.id ?? null,
    (id, previous) => {
      if (previous && previous !== id) sessionEventStream.release(previous);
      if (!id || !isPersistedSessionId(id)) return;
      sessionEventStream.acquire(id);
      invalidateReconcile();
      // 进入会话无条件回查：面板打开前跑完的那一轮没有观众，这是唯一的对齐入口。
      void reconcileSessionAfterStream(id);
    },
    {immediate: true},
  );

  /**
   * 执行状态变化：作废在途回查响应（它们属于旧状态的世界），并在落回非运行态时对齐一次。
   */
  watch(
    () => current.value?.runStatus,
    (status, previous) => {
      if (status === previous) return;
      invalidateReconcile();
      if (isSessionRunning(String(status))) return;
      const owner = current.value?.id ?? null;
      if (owner) void reconcileSessionAfterStream(String(owner));
    },
  );

  // ---------- 发送 ----------
  let hasOptimisticSend = false;

  const dropOptimisticMessage = (session: ChatSession, message: ChatMessage): void => {
    const index = session.messages.findIndex(item => item.id === message.id);
    if (index >= 0) session.messages.splice(index, 1);
  };

  const sending = useChatSending({
    currentActiveSession: current,
    ensureSubscribed,
    reconnectStream,
    reconcileSessionAfterStream: sessionId => reconcileSessionAfterStream(sessionId),
    scrollToBottomForce,
    onSendFailure: (sessionId) => {
      if (hasOptimisticSend && String(current.value?.id) === sessionId) {
        streamRouter.markUserMessageUnsent();
      }
      if (isPersistedSessionId(sessionId)) void reconcileSessionAfterStream(sessionId);
    },
  });

  /**
   * 重发 / 编辑并重发 / 暂停态恢复（与主视图同一份规则与判定）。
   *
   * <p>面板与主视图的差异只在「会话从哪里来」：这里的命令会话 id 取自本面板当前会话，
   * 而不是主视图的 `localActiveId`。</p>
   */
  const executionControls = useChatExecutionControls({
    session: current,
    isSubmitting: computed(() => sending.isSubmitting.value),
    ensureSubscribed,
    reconcile: reconcileSessionAfterStream,
    buildCommand: text => ({
      input: text,
      sessionId: toServerSessionId(current.value?.id),
      workDir: '',
      workspaceId: toServerId(current.value?.workspaceId),
      plan: false,
      draftImageIds: [],
      attachmentIds: [],
    }),
    onResendAccepted: (session) => {
      if (current.value?.id !== session.id) return;
      invalidateReconcile();
      streamRouter.bindRootSession(null);
      streamRouter.bindRootSession(session);
    },
  });

  /** 暂停态输入区的恢复动作条：与主视图共用同一份判定（挂起且无待审批卡片）。 */
  const pausedActions = computed(() => executionControls.paused.value
    ? {resuming: executionControls.isResuming.value, resume: executionControls.resume}
    : null);

  /**
   * 发送一条消息。
   *
   * <p>与主视图的差别只有两处：面板不渲染待发送队列，入队（说明此刻本会话还有一轮在跑）
   * 时不保留乐观气泡，交给回查把权威状态拉回来；重发弹窗开着时不允许再发新消息，与大视图同口径。</p>
   */
  const handleSendMessage = async (
    text: string,
    plan: boolean,
    images: DraftImageRef[] = [],
    attachments: SessionAttachmentRef[] = [],
    inputSchemas: ChatInputSchema[] = [],
  ): Promise<boolean> => {
    const session = current.value;
    if (!session || sending.isSubmitting.value
      || executionControls.resending.value || executionControls.editTarget.value) return false;
    const imageUrls = images.map(image => draftImageUrl(session.id, image.id));
    const optimisticAttachments = attachments.map(toOptimisticMessageAttachment);
    const submittedSchemas = cloneInputSchemas(inputSchemas);
    const optimistic = isSessionRunning(session.runStatus)
      ? undefined
      : streamRouter.pushUserMessage(text, imageUrls, optimisticAttachments, submittedSchemas);
    hasOptimisticSend = !!optimistic;
    if (optimistic) scrollToBottomForce();
    try {
      const command: ChatCommand = {
        input: text,
        sessionId: toServerSessionId(session.id),
        workDir: '',
        workspaceId: toServerId(session.workspaceId),
        plan,
        draftImageIds: images.map(image => image.id),
        attachmentIds: attachments.map(item => item.id),
        inputSchemas: submittedSchemas.length ? submittedSchemas : undefined,
      };
      const acceptance = await sending.handleSendMessage(command);
      if (!acceptance || 'stopped' in acceptance) {
        if (optimistic) dropOptimisticMessage(session, optimistic);
        return false;
      }
      if ('pendingId' in acceptance) {
        if (optimistic) dropOptimisticMessage(session, optimistic);
        // 面板不渲染待发送队列：这一条进了队列，界面上什么都不会出现，
        // 必须给一句提示；草稿同样要清（否则下次进这会话又被灌回输入框）。
        draft.clearAfterSend();
        toast(t('chat.pending.queued'));
        void reconcileSessionAfterStream(String(session.id));
        return false;
      }
      if (optimistic) {
        // 从响应式数组里取回对象再改：push 返回的是原始对象，直接改它不会触发重渲染。
        const displayed = session.messages.find(message => message.id === optimistic.id) ?? optimistic;
        displayed.turnId = acceptance.turnId;
        adoptAcceptedAttachments(displayed, acceptance.userAttachments);
        if (acceptance.userInputSchemas?.length) {
          displayed.inputSchemas = cloneInputSchemas(acceptance.userInputSchemas);
        }
      }
      // 受理成功＝这条草稿已经交出去：清空服务端草稿的正文与图片引用，
      // 否则下次进这个会话会把刚发出去的内容又灌回输入框。
      draft.clearAfterSend();
      return true;
    } finally {
      hasOptimisticSend = false;
    }
  };

  /**
   * 重发一条「未发送」的提问（受理被拒的幽灵气泡）。
   *
   * <p>先移除那条气泡，再走完整发送链路：新气泡由发送链路自己 push，不复用旧气泡 ——
   * 复用会让「未发送」标记跟着进历史，与后端事实冲突。与主视图同一口径。</p>
   */
  const handleResendUnsent = async (messageId: string): Promise<void> => {
    const target = current.value?.messages?.find(message => message.id === messageId);
    if (!target || target.unsent !== true) return;
    streamRouter.removeUnsentUserMessage(messageId);
    await handleSendMessage(target.content, false);
  };

  /** 上传草稿图片：字节落在本会话的草稿里（与主输入区同一接口）。 */
  const uploadImage = (file: File): Promise<DraftImageRef | null> => draft.uploadImage(file);
  /** 删本会话的草稿图片（不删字节就会被会话级张数上限挡下，与主输入区同一条链路）。 */
  const deleteImage = (imageId: string): Promise<void> => draft.deleteImage(imageId);
  /** 上传文档/文本附件：字节落在本会话的附件目录里。 */
  const uploadAttachment = (file: File, sourcePath?: string): Promise<SessionAttachmentRef | null> => draft.uploadAttachment(file, sourcePath);

  // ---------- 卡片决策（人工在环：审批 / 多选） ----------
  const applyCardReceipt = (receipt: ToolCallDecisionReceipt): void => {
    const updated = receipt?.toolCall;
    if (!updated || updated.id == null) return;
    const updatedId = String(updated.id);
    for (const message of current.value?.messages ?? []) {
      if (!message.promptCards?.length) continue;
      const index = message.promptCards.findIndex(card => String(card.id) === updatedId);
      if (index >= 0) message.promptCards[index] = updated;
    }
  };

  const decideToolCall: ToolDecisionHandler = async (payload) => {
    const receipt = await chatApi.decideToolCall(payload);
    applyCardReceipt(receipt);
    return receipt;
  };

  const answerChoices: ChoiceAnswersHandler = async (payload) => {
    const receipt = await chatApi.answerChoices(payload);
    for (const toolCall of receipt.toolCalls) {
      applyCardReceipt({...receipt, decision: 'ANSWERED', toolCall});
    }
    return receipt;
  };

  /** 载入请求序号：切换面板会话时，迟到的响应不得覆写新会话。 */
  let loadVersion = 0;

  // ---------- 装载 / 卸下 ----------
  /** 载入一条会话（详情含消息首屏、轮次摘要与块视图，全部来自既有会话接口）。 */
  const loadSession = async (id: string): Promise<void> => {
    const version = ++loadVersion;
    loading.value = true;
    loadError.value = '';
    try {
      const result = await chatApi.fetchSessionDetail(id);
      if (disposed || version !== loadVersion) return;
      if (!result.ok) {
        loadError.value = result.error;
        return;
      }
      const index = localSessions.value.findIndex(session => session.id === result.data.id);
      if (index >= 0) localSessions.value.splice(index, 1, result.data);
      else localSessions.value = [result.data];
      activeId.value = result.data.id;
    } catch (error) {
      if (disposed || version !== loadVersion) return;
      loadError.value = error instanceof Error ? error.message : t('chat.view.sessionLoadFailed');
    } finally {
      if (version === loadVersion) {
        loading.value = false;
        // 载入完成即确立初始落点：与主会话同一个入口，从底部开始看最新一轮。
        scrollToInitialAnchor();
      }
    }
  };

  /** 卸下当前会话（面板清空 / 被删后由宿主调用）：本地实体与订阅一并收掉。 */
  const clearSession = (): void => {
    // 在途的载入回执作废：否则清空后迟到的那份会把会话又装回来。
    loadVersion += 1;
    loading.value = false;
    localSessions.value = [];
    activeId.value = null;
  };

  onBeforeUnmount(() => {
    disposed = true;
    pendingTimers.forEach(id => window.clearTimeout(id));
    pendingTimers.clear();
    sending.abortInFlight();
    const id = current.value?.id ?? null;
    if (id) sessionEventStream.release(id);
    streamRouter.bindRootSession(null);
  });

  /**
   * 写接口返回的权威会话视图落回本面板持有的那一条会话。
   *
   * <p>执行绑定（团队 / 单 Agent）就是会话行上的字段，写成功后以服务端回
   * 值为准，否则界面就与库里分岔。</p>
   */
  const applyExecutionBinding = (vo: SessionVO): void => {
    const target = localSessions.value.find(item => item.id === String(vo.id));
    if (!target) return;
    target.teamId = vo.teamId ?? null;
    target.executorAgentId = vo.executorAgentId ?? null;
    target.executorAgentName = vo.executorAgentName ?? null;
  };

  return {
    // 会话
    current,
    sessions: localSessions,
    activeId,
    messages,
    displayedMessages,
    messageTurnMap,
    lastAssistantIndex,
    loading,
    loadError,
    contextUsage,
    // 任务进度
    backgroundTasks,
    checklist,
    subAgents,
    executing,
    // 事件流
    streamHealthState,
    // 发送
    isSending: sending.isSending,
    sendFailureNotice: sending.sendFailureNotice,
    dismissSendFailure: sending.dismissSendFailure,
    handleSendMessage,
    handleResendUnsent,
    handleStopGeneration: sending.handleStopGeneration,
    // 消息动作：重发 / 编辑并重发 / 暂停态恢复（与主视图同一份实现）
    executionControls,
    pausedActions,
    uploadImage,
    deleteImage,
    uploadAttachment,
    // 卡片决策
    decideToolCall,
    answerChoices,
    // 历史与滚动
    isLoadingMoreHistory,
    historyLoadError,
    handleLoadMoreHistory,
    handleRetryLoadMoreHistory,
    shouldAutoScroll,
    isNearBottom,
    handleMessagesScroll,
    handleMessagesWheel,
    handleTouchStart,
    handleTouchMove,
    handleScrollToBottomClick,
    scrollToBottomForce,
    // 装载 / 卸下 / 重连
    loadSession,
    clearSession,
    reconnectStream,
    // 草稿
    saveDraftNow: draft.saveNow,
    // 执行绑定：写接口回值落回本地会话
    applyExecutionBinding,
  };
}
