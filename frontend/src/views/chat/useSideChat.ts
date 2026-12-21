import {computed, nextTick, onBeforeUnmount, ref, type Ref, watch} from 'vue';
import {chatApi} from '../../services/chat';
import {SessionAPI} from '../../services/session';
import type {ChatMessage, ChatMode, ChatSession, ModelConfig, SessionVO, ToolCallDecisionReceipt} from '../../types/chat';
import type {AgentEvent} from '../../types/Event';
import type {ChoiceAnswersHandler, ToolDecisionHandler} from '../../types/toolDecision';
import type {ChatCommand} from '../../services/dto/chat_command';
import type {DraftImageRef, SessionAttachmentRef} from '../../services/draft';
import {draftImageUrl} from '../../services/draft';
import type {ChatInputCommands} from '../../types/chatInputCommands';
import {buildMessageTurnMap, isSessionRunning} from '../../utils/session';
import {toSubSessionItems} from '../../utils/subSessionItems';
import type {SubSessionItem} from '../../components/chat/SubAgentSidePanel.vue';
import {toSubmitMode} from '../../utils/chatCommand';
import {isPersistedSessionId, toServerId, toServerSessionId} from '../../utils/ids';
import {adoptAcceptedAttachments, toOptimisticMessageAttachment} from '../../utils/messageAttachment';
import {isOk} from '../../utils/api';
import {useChatDraft} from '../../composables/useChatDraft';
import {useConfirm} from '../../composables/useConfirm';
import {useChatHistory} from './useChatHistory';
import {useChatScroll} from './useChatScroll';
import {useChatSending} from './useChatSending';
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

/** 侧栏会话切换器条目：只承载「能选出来」所需的最小事实。 */
export interface SideChatSummary {
  id: string;
  title: string;
  runStatus?: string;
}

export interface SideChatOptions {
  /**
   * 来源会话 id（根或子）。
   *
   * <p>它只作内容来源：侧栏会话自己的 {@code root_session_id} 恒为 0，与来源会话没有父子语义。</p>
   */
  sourceSessionId: Ref<string | null>;
  /** 消息容器引用（滚动跟随与分页补偿都要它）。 */
  messagesContainerRef: Ref<any>;
  /** 输入区命令面（草稿的正文与附件只经它读写，不另存第二份）。 */
  inputCommands: () => ChatInputCommands | null;
}

/**
 * 侧栏聊天的会话面板（单个面板一份完整作用域）。
 *
 * <p><b>为什么不复用 {@link useChatView}</b>：那是一整页（会话列表、工作空间、草稿、设置、子会话抽屉…）
 * 的编排层，复用它会把 `fetchSessions()` 的全量列表、草稿会话和主视图的单根流一起拖进来。
 * 侧栏需要的只是「一条会话 + 一条自己的事件流 + 一个输入区」。</p>
 *
 * <p><b>为什么流与路由器必须各建一份</b>：{@link SessionEventStream} 是「根会话 id → 连接」的管理器，
 * 侧栏是独立根（键＝自身 id），与主会话桶互不相干；而 {@link StreamSessionRouter} 只绑一条根会话，
 * 共用会让两个面板抢同一个 reducer。{@code reconnect()} 会重连本实例的全部连接，也不能共用。</p>
 *
 * <p><b>为什么只放一条会话在 {@code localSessions}</b>：{@link useChatHistory} 的入参契约是
 * 「会话数组 + 当前会话」，它的回查按 id 找目标、找不到才新建。只放当前侧栏那一条，
 * 历史分页、轮次视图 upsert、失败轮补气泡这些规则就与主会话完全同一份实现，不必抄第二遍。</p>
 */
export function useSideChat(options: SideChatOptions) {
  const {sourceSessionId, messagesContainerRef, inputCommands} = options;
  const chatSessionStore = useChatSessionStore();
  const userConfig = useUserConfigStore();
  const {confirm, notice, busy} = useConfirm();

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

  // ---------- 会话状态（当前侧栏会话只放一条） ----------
  const localSessions = ref<ChatSession[]>([]);
  const activeId = ref<string | null>(null);
  const current = computed<ChatSession | null>(
    () => localSessions.value.find(session => session.id === activeId.value) ?? null,
  );
  const messages = computed<ChatMessage[]>(() => current.value?.messages ?? []);
  const messageTurnMap = computed(() => buildMessageTurnMap(messages.value, current.value?.turns));
  const lastAssistantIndex = computed(() => {
    const list = messages.value;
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

  // ---------- 任务进度（与主视图用同一组数据源组合式：后台任务 / 清单 / 团队协作） ----------
  /**
   * 后台任务数据源。
   *
   * <p>侧栏会话自己就是根，按自身 id 订阅；未落库的 id 不发请求（与主视图同上一个口径）。</p>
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

  const summaries = ref<SideChatSummary[]>([]);
  const loading = ref(false);
  const creating = ref(false);
  const deleting = ref(false);
  const loadError = ref('');
  const models = ref<ModelConfig[]>([]);
  /** 创建时继承自来源会话「进行中第几轮」，按侧栏会话 id 记账；重开面板后自然为空。 */
  const inheritRounds = ref<Record<string, number>>({});
  const inheritRound = computed(() => {
    const id = current.value?.id;
    return id ? inheritRounds.value[id] ?? null : null;
  });

  /**
   * 草稿正文与图片：与主视图同一实现。
   *
   * <p>侧栏会话是正式会话，草稿就存在它自己的 session 草稿里；四个保存时机（切会话前、失焦、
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
   * <p>侧栏是独立根，事件体的 {@code sessionId} 只可能是它自己：仍然按 id 比对，
   * 是为了不把「属于别的会话的帧」误记成本面板的运行态（共用流时这是唯一的防线）。</p>
   */
  const applyRunStatusFromEvent = (event: AgentEvent): void => {
    const session = current.value;
    if (!session) return;
    const eventSessionId = event.metaData?.sessionId ? String(event.metaData.sessionId) : null;
    if (eventSessionId && eventSessionId !== String(session.id)) return;
    if (event.type === 'EXECUTION_STARTED' || event.type === 'EXECUTION_RESUME') {
      session.runStatus = 'RUNNING';
      return;
    }
    if (event.type === 'EXECUTION_SUSPENDED') {
      session.runStatus = 'SUSPENDED';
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
    onEvent: (event) => {
      if (!acceptsChatEvent(current.value, event)) return;
      checklist.onEvent(event);
      streamRouter.dispatch(event);
      if (isRunStatusEvent(event.type)) applyRunStatusFromEvent(event);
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
   * 发送一条侧栏消息。
   *
   * <p>与主会话的差别只有一处：侧栏不渲染待发送队列，入队（说明此刻本会话还有一轮在跑）
   * 时不保留乐观气泡，交给回查把权威状态拉回来。</p>
   */
  const handleSendMessage = async (
    text: string,
    mode: ChatMode,
    images: DraftImageRef[] = [],
    attachments: SessionAttachmentRef[] = [],
  ): Promise<boolean> => {
    const session = current.value;
    if (!session || sending.isSubmitting.value) return false;
    const imageUrls = images.map(image => draftImageUrl(session.id, image.id));
    const optimisticAttachments = attachments.map(toOptimisticMessageAttachment);
    const optimistic = isSessionRunning(session.runStatus)
      ? undefined
      : streamRouter.pushUserMessage(text, imageUrls, optimisticAttachments);
    hasOptimisticSend = !!optimistic;
    if (optimistic) scrollToBottomForce();
    try {
      const command: ChatCommand = {
        input: text,
        sessionId: toServerSessionId(session.id),
        workDir: '',
        workspaceId: toServerId(session.workspaceId),
        mode: toSubmitMode(mode),
        draftImageIds: images.map(image => image.id),
        attachmentIds: attachments.map(item => item.id),
      };
      const acceptance = await sending.handleSendMessage(command);
      if (!acceptance || 'stopped' in acceptance) {
        if (optimistic) dropOptimisticMessage(session, optimistic);
        return false;
      }
      if ('pendingId' in acceptance) {
        if (optimistic) dropOptimisticMessage(session, optimistic);
        void reconcileSessionAfterStream(String(session.id));
        return false;
      }
      if (optimistic) {
        // 从响应式数组里取回对象再改：push 返回的是原始对象，直接改它不会触发重渲染。
        const displayed = session.messages.find(message => message.id === optimistic.id) ?? optimistic;
        displayed.turnId = acceptance.turnId;
        adoptAcceptedAttachments(displayed, acceptance.userAttachments);
      }
      // 受理成功＝这条草稿已经交出去：清空服务端草稿的正文与图片引用，
      // 否则下次进这个侧栏会话会把刚发出去的内容又灌回输入框。
      draft.clearAfterSend();
      return true;
    } finally {
      hasOptimisticSend = false;
    }
  };

  /** 上传草稿图片：字节落在侧栏自己的会话草稿里（与主输入区同一接口）。 */
  const uploadImage = (file: File): Promise<DraftImageRef | null> => draft.uploadImage(file);
  /** 删侧栏自己的草稿图片（不删字节就会被会话级张数上限挡下，与主输入区同一条链路）。 */
  const deleteImage = (imageId: string): Promise<void> => draft.deleteImage(imageId);
  /** 上传文档/文本附件：字节落在侧栏自己的会话附件目录里。 */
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
    const receipt = await chatApi.decideToolCall(
      payload.conversationId,
      payload.toolCallId,
      payload.action,
      payload.text ?? '',
      payload.expectedVersion ?? null,
    );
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

  // ---------- 侧栏会话的建 / 查 / 切换 ----------
  /** 刷新切换器条目（来源会话名下全部侧栏会话，最新在前）。 */
  const refreshSummaries = async (source: string): Promise<SideChatSummary[]> => {
    const result = await SessionAPI.listSideChats(source);
    if (!isOk(result.code)) {
      loadError.value = result.errMsg || t('chat.sideChat.loadFailed');
      return summaries.value;
    }
    summaries.value = (result.data ?? []).map(vo => ({
      id: String(vo.id),
      title: vo.name || t('chat.sideChat.untitled'),
      runStatus: vo.runStatus,
    }));
    return summaries.value;
  };

  /** 建侧栏会话的请求单飞：连点只落一条会话行（后端不做同源唯一约束，防连点在前端）。 */
  let creatingPromise: Promise<string | null> | null = null;

  const createSession = async (source: string): Promise<string | null> => {
    if (creatingPromise) return creatingPromise;
    creating.value = true;
    const task = (async (): Promise<string | null> => {
      try {
        const result = await SessionAPI.createSideChat(source);
        const created = result.data?.session;
        if (!isOk(result.code) || created?.id == null) {
          loadError.value = result.errMsg || t('chat.sideChat.createFailed');
          return null;
        }
        // 继承轮次只在创建这一刻成立：来源会话当时正在跑，继承的是内存里最新的轮末上下文。
        // 不落库、不做二次查询 —— 其余入口（切换、重开面板）本来就没有这个事实可讲。
        if (result.data?.inheritRound != null) inheritRounds.value[String(created.id)] = result.data.inheritRound;
        await refreshSummaries(source);
        return String(created.id);
      } catch (error) {
        loadError.value = error instanceof Error ? error.message : t('chat.sideChat.createFailed');
        return null;
      } finally {
        creating.value = false;
      }
    })();
    creatingPromise = task;
    try {
      return await task;
    } finally {
      if (creatingPromise === task) creatingPromise = null;
    }
  };

  /** 载入一条侧栏会话（详情含消息首屏、轮次摘要与块视图，全部来自既有会话接口）。 */
  const loadSession = async (id: string): Promise<void> => {
    loading.value = true;
    loadError.value = '';
    try {
      const result = await chatApi.fetchSessionDetail(id);
      if (disposed) return;
      if (!result.ok) {
        loadError.value = result.error;
        return;
      }
      const index = localSessions.value.findIndex(session => session.id === result.data.id);
      if (index >= 0) localSessions.value.splice(index, 1, result.data);
      else localSessions.value = [result.data];
      activeId.value = result.data.id;
    } catch (error) {
      loadError.value = error instanceof Error ? error.message : t('chat.sideChat.loadFailed');
    } finally {
      loading.value = false;
      // 载入完成即确立初始落点：与主会话同一个入口，从底部开始看最新一轮。
      scrollToInitialAnchor();
    }
  };

  /** 打开面板：优先找回最新一条既有侧栏会话，没有才新建（C2 的找回语义）。 */
  const open = async (): Promise<void> => {
    const source = sourceSessionId.value;
    if (!source) return;
    loading.value = true;
    loadError.value = '';
    try {
      const existing = await refreshSummaries(source);
      const target = existing[0]?.id ?? await createSession(source);
      if (target) await loadSession(target);
    } finally {
      loading.value = false;
    }
  };

  /** 新建一条侧栏会话并切过去（每次「新侧栏」＝一条新会话行）。 */
  const startNewSession = async (): Promise<void> => {
    const source = sourceSessionId.value;
    if (!source) return;
    const created = await createSession(source);
    if (created) await loadSession(created);
  };

  /** 切换到另一条既有侧栏会话。 */
  const switchTo = async (id: string): Promise<void> => {
    if (!id || id === activeId.value) return;
    await loadSession(id);
  };

  /** 重新加载当前侧栏会话（失败态的重试入口）。 */
  const retryLoad = async (): Promise<void> => {
    if (activeId.value) await loadSession(activeId.value);
    else await open();
  };

  /**
   * 删除当前侧栏会话。
   *
   * <p>走与主列表同一个删除接口（整树删除，侧栏自己的树就是它一条）：执行中的会话由后端拒绝，
   * 前端先用 runStatus 挡一次，省掉一个注定被拒的往返。删掉后若还有别的侧栏会话就切到最新那条，
   * 一条都不剩时把面板留在「还没有侧栏会话」态 —— 不自动新建，那等于删了又立刻塞一条回去。</p>
   */
  const deleteCurrent = async (): Promise<void> => {
    const session = current.value;
    if (!session) return;
    if (isSessionRunning(session.runStatus)) {
      void notice(t('chat.sidebar.deleteSessionActiveBlocked'));
      return;
    }
    const ok = await confirm({
      title: t('chat.sidebar.deleteSession'),
      content: t('chat.sidebar.deleteSessionConfirm', {name: session.title || t('chat.sideChat.untitled')}),
      type: 'danger',
      confirmText: t('common.remove'),
    });
    if (!ok) return;

    deleting.value = true;
    const closeBusy = busy({content: t('chat.view.deletingSession')});
    try {
      const result = await chatApi.deleteSession(session.id);
      if (!result.ok) {
        void notice(result.message);
        return;
      }
      const source = sourceSessionId.value;
      const remaining = source ? await refreshSummaries(source) : [];
      localSessions.value = [];
      activeId.value = null;
      const next = remaining.find(item => item.id !== session.id);
      if (next) await loadSession(next.id);
    } finally {
      closeBusy();
      deleting.value = false;
    }
  };

  const loadModels = async (): Promise<void> => {
    const result = await chatApi.fetchModels();
    if (result.ok) models.value = result.data;
  };

  // 面板挂载即打开：来源会话为空时什么都不做（面板本身也不该被挂出来）。
  watch(sourceSessionId, () => { void open(); }, {immediate: true});
  void loadModels();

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
   * <p>执行绑定（团队 / 单 Agent）与发送意图就是会话行上的三个字段，写成功后以服务端
   * 回值为准，否则界面就与库里分岔。</p>
   */
  const applyExecutionBinding = (vo: SessionVO): void => {
    const target = localSessions.value.find(item => item.id === String(vo.id));
    if (!target) return;
    target.teamId = vo.teamId ?? null;
    target.executorAgentId = vo.executorAgentId ?? null;
    target.executorAgentName = vo.executorAgentName ?? null;
    target.submitMode = vo.submitMode;
  };

  return {
    // 会话
    current,
    sessions: localSessions,
    activeId,
    summaries,
    messages,
    messageTurnMap,
    lastAssistantIndex,
    loading,
    creating,
    deleting,
    loadError,
    contextUsage,
    inheritRound,
    models,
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
    handleStopGeneration: sending.handleStopGeneration,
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
    isNearBottom,
    handleMessagesScroll,
    handleMessagesWheel,
    handleTouchStart,
    handleTouchMove,
    handleScrollToBottomClick,
    scrollToBottomForce,
    // 会话切换
    open,
    startNewSession,
    switchTo,
    retryLoad,
    deleteCurrent,
    reconnectStream,
    // 草稿
    saveDraftNow: draft.saveNow,
    // 执行绑定：写接口回值落回本地会话
    applyExecutionBinding,
  };
}
