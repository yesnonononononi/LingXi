import {computed, onBeforeUnmount, ref, watch, type Ref} from 'vue';
import {chatApi} from '../../services/chat';
import {AgentAPI} from '../../services/agent';
import type {ChatMessage, ChatSession, SubSessionVO, ToolCallDecisionReceipt} from '../../types/chat';
import type {AgentEvent} from '../../types/Event';
import type {BackgroundTaskChanged} from '../../types/backgroundTask';
import type {PendingQueueChanged} from '../../types/pendingQueue';
import type {ChoiceAnswersHandler, ToolDecisionHandler} from '../../types/toolDecision';
import type {ChatInputCommands} from '../../types/chatInputCommands';
import {buildMessageTurnMap, buildSessionMarkdown, isSessionRunning} from '../../utils/session';
import {revealFileInFolder, saveUserFile} from '../../utils/platform';
import {toSubSessionItems} from '../../utils/subSessionItems';
import type {SubSessionItem} from '../../components/chat/SubAgentSidePanel.vue';
import {isPersistedSessionId} from '../../utils/ids';
import {useChatDraft} from '../../composables/useChatDraft';
import {useConfirm} from '../../composables/useConfirm';
import {classifyResult, resolveUserFacingMessage} from '../../services/interceptor';
import {useChatHistory} from './useChatHistory';
import {useChatScroll} from './useChatScroll';
import {useChatSending} from './useChatSending';
import {locateSessionMessage} from './sessionMessageLocator';
import {useChatExecutionControls} from './useChatExecutionControls';
import {useBackgroundTasks} from './useBackgroundTasks';
import {useChecklist} from './useChecklist';
import {StreamSessionRouter} from './streamSessionRouter';
import {SessionEventStream, type StreamHealthState} from './sessionEventStream';
import {acceptsChatEvent} from './chatExecutionState';
import {recordTokenAuditSnapshot, toTokenAuditNumber} from './tokenAuditStream';
import {useChatSessionStore} from '../../stores/chatSessionStore';
import {useUserConfigStore} from '../../stores/userConfigStore';
import {resolveContextUsageWindow} from './contextUsagePresentation';
import {t} from '../../i18n';

/** 发送前等待 READY 的上限（毫秒）：超时就重挂一次，仍不就绪则显式报失败。 */
const SUBSCRIBE_READY_TIMEOUT_MS = 5000;

/**
 * 调用方的独有能力（主视图 vs 分屏 / 侧栏对话）挂进来的口子。
 *
 * <p>每一条都对应一个真实消费方，没有「可能以后要用」的预留钩子。</p>
 */
export interface SessionCoreExtensions {
  /** 事件进状态机前的分流：返回 true = 已消费，内核立刻 return（用量审计快照 / 上下文事实）。 */
  consumeEventBeforeDispatch?: (event: AgentEvent) => boolean;
  /** 状态机派发之后的附加消费（子会话任务进度 / 任务结果通知 / 浏览器 HUD）。 */
  onEventAfterDispatch?: (event: AgentEvent) => void;
  /** 后台任务事件的第二个消费者（内核已喂给本面板的后台任务源）。 */
  onBackgroundTaskEvent?: (event: BackgroundTaskChanged) => void;
  /** 待发送队列变化：内核不渲染队列，只把事件交出去。 */
  onPendingQueueChanged?: (event: PendingQueueChanged) => void;
  /** 断线 / 重连成功：内核已做对齐，这里补调用方自己的刷新（任务进度、待发送队列）。 */
  onStreamSettled?: (sessionId: string, kind: 'closed' | 'resubscribed') => void;
  /** 路由器发现 / 终结子会话时的通知（主视图的子会话抽屉）。 */
  onSubSessionDiscovered?: (subVO: SubSessionVO) => void;
  onSubSessionTerminated?: (subId: string) => void;
  /** 回查时连带刷新当前查看的子会话历史。 */
  reconcileSubSessions?: (ownerSessionId: string) => Promise<void>;
  /** 上传附件 / 图片时还没有会话：按调用方的建法补一条（主视图的草稿会话）。 */
  resolveDraftSessionId?: () => Promise<string | null>;
  /** 草稿归属的会话 id（省略＝当前会话）。 */
  draftSessionId?: () => string | null;
  /** 执行落回空闲终态（IDLE）时调用方自己的收尾（浏览器 HUD 释放）；SUSPENDED 属于挂起等待人工介入，不触发。 */
  onLeaveRunning?: () => void;
}

export interface SessionCoreOptions {
  /** 会话列表与当前会话 id：由调用方持有，内核只读不持有（侧栏行与当前会话是同一个对象）。 */
  sessions: Ref<ChatSession[]>;
  activeId: Ref<string | null>;
  /** 消息容器（滚动跟随与分页补偿都要它）。 */
  messagesContainerRef: Ref<any>;
  /** 输入区命令面（草稿的正文与附件只经它读写，不另存第二份）。 */
  inputCommands: () => ChatInputCommands | null;
  /** 当前会话是否绑定了外部 ACP 智能体（由输入区解析后上抛）。 */
  isExternalAgent?: Ref<boolean>;
  /** 流连接键（根会话 id）：省略＝会话自身即根；主视图按 resolveRootSessionId 把子会话也归到根。 */
  streamSessionId?: (session: ChatSession) => string | null;
  extensions?: SessionCoreExtensions;
}

/**
 * 单会话运行态内核：**一条会话 + 它自己的事件流 + 它自己的输入区**。
 *
 * <p>三个消费方共用这一份实现：主视图（{@code useChatView}）、侧栏对话（{@code useSideChat}）、
 * 会话拆分分屏（{@code ChatSplitPane}）。它们只在两件事上不同 —— 「这条会话从哪来」（会话列表由调用方
 * 持有）与「有哪些独有能力」（{@link SessionCoreExtensions}）。事件流、历史对账、发送、执行控制、
 * 草稿、滚动、卡片决策的规则完全一致，抄第二份等于让三处各演化一套：本仓库已经因此返工过两轮
 * （{@code inputSchemas} 丢传、思考骨架缺失、终态 {@code runStatus} 死代码、标题改名漏接）。</p>
 *
 * <p><b>为什么流与路由器必须每个面板一份</b>：{@link SessionEventStream} 是「根会话 id → 连接」的管理器，
 * 各自持有一份实例才互不接管；{@link StreamSessionRouter} 只绑一条根会话，共用会让多个面板抢同一个
 * reducer。{@code reconnect()} 会重连本实例的全部连接，同样不能共用。</p>
 *
 * <p><b>为什么会话数组由调用方给</b>：主视图的当前会话就是侧栏列表里的那一行（同一个响应式对象），
 * 内核若自己另存一份实体，列表与正文立刻分叉；分屏只放一条也没问题 —— 传一个只有它的列表即可。</p>
 *
 * <p><b>为什么不在这里做「发送一条消息」</b>：主视图的发送编排深度耦合了草稿会话幂等建、待发送队列占位
 * 交接与受理后的列表转正，分屏与侧栏没有这些。内核只出零件（{@code sending / streamRouter /
 * ensureSubscribed / draft / executionControls / dropOptimisticMessage}），各自薄编排。</p>
 */
export function useSessionCore(options: SessionCoreOptions) {
  const {sessions, activeId, messagesContainerRef, inputCommands} = options;
  const ext = options.extensions ?? {};
  /** 连接键：默认会话自身即根（非持久化 id 不订阅）。 */
  const streamSessionId = options.streamSessionId
    ?? ((session: ChatSession) => (isPersistedSessionId(session.id) ? String(session.id) : null));

  const chatSessionStore = useChatSessionStore();
  const userConfig = useUserConfigStore();
  const {notice, confirm} = useConfirm();

  /** 统一登记组件内所有 `setTimeout`，卸载时一并清理（回调不能在销毁后的状态上跑）。 */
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

  // ---------- 会话状态 ----------
  const current = computed<ChatSession | null>(
    () => sessions.value.find(session => session.id === activeId.value) ?? null,
  );
  const messages = computed<ChatMessage[]>(() => current.value?.messages ?? []);
  /**
   * 面板展示的消息列表。
   *
   * <p>正文唯一来源仍是会话实体的 `messages`；RUNNING 且最后一条是 user 时补一个进行中骨架，
   * 避免「已发送但首个响应未到」的空窗。</p>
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
  /** 末轮 id（最后一条带 turnId 的消息）：改动清单面板据此查询本轮净改动。 */
  const lastTurnId = computed<string | null>(() => {
    const list = displayedMessages.value;
    for (let index = list.length - 1; index >= 0; index--) {
      const turnId = list[index]?.turnId;
      if (turnId) return String(turnId);
    }
    return null;
  });
  /** 末轮已落盘的文件编辑次数：改动清单面板把它当回查信号，避免流式正文帧放大请求。 */
  const lastTurnFileEditCount = computed<number>(() => {
    const turnId = lastTurnId.value;
    if (!turnId) return 0;
    const bubble = displayedMessages.value.find(message => message.role === 'assistant' && message.turnId === turnId);
    return (bubble?.toolCalls ?? []).filter(trace => !!trace.recordId).length;
  });
  /** 上下文用量指示器：存储层优先、回落会话快照，分母按当前档位的窗口算。 */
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

  // ---------- 任务进度（后台任务 / 清单 / 团队协作同一组数据源） ----------
  /** 后台任务数据源：本面板这条会话就是根，未落库的 id 不发请求。 */
  const backgroundTasks = useBackgroundTasks(computed(() => {
    const session = current.value;
    return session && isPersistedSessionId(String(session.id)) ? String(session.id) : null;
  }));
  /** 清单数据源：会话键沿用后台任务那个 computed，两个胶囊看的是同一个会话。 */
  const checklist = useChecklist(backgroundTasks.sessionId);
  /** 团队协作胶囊成员：与主会话同一份派生实现（见 {@link toSubSessionItems}）。 */
  const subAgents = computed<SubSessionItem[]>(() => toSubSessionItems(current.value));
  /** 本轮是否执行中：清单胶囊据此区分「进行中」与「已收口」。 */
  const executing = computed<boolean>(() => current.value?.runStatus === 'RUNNING');

  // ---------- 草稿 ----------
  /**
   * 草稿正文与图片。
   *
   * <p>四个保存时机（切会话前、失焦、窗口关闭前、发送受理后清空）全由这个组合式负责，
   * 面板只提供读写桥。没有会话时上传要走调用方的建法（主视图的草稿会话幂等取/建）。</p>
   */
  const draft = useChatDraft({
    sessionId: () => ext.draftSessionId?.() ?? current.value?.id ?? null,
    readText: () => inputCommands()?.getInputText() ?? '',
    writeText: text => inputCommands()?.setInputText(text),
    readImages: () => inputCommands()?.getDraftImageRefs() ?? [],
    applyImages: (sessionId, images) => inputCommands()?.applyDraftImages(sessionId, images),
    resolveSessionId: ext.resolveDraftSessionId,
  });

  // ---------- 滚动 ----------
  const lastKnownFirstMsgId = ref<string | null>(null);
  const lastKnownLastMsgId = ref<string | null>(null);
  const resetScrollAnchors = (): void => {
    lastKnownFirstMsgId.value = null;
    lastKnownLastMsgId.value = null;
  };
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
    disableAutoScroll,
    handleScrollToBottomClick,
  } = useChatScroll({messagesContainerRef});

  /**
   * 消息数组整体替换时的滚动跟随（触顶前置插入不滚到底）。
   *
   * <p>这条 watch 只覆盖「数组被整体替换」：{@link displayedMessages} 在无运行骨架时直接返回
   * `session.messages` 本体，乐观提问又是原地 push，引用不变 ⇒ 这里不会触发。所以
   * 「用户发消息后必须贴底」由发送链路自己调 {@link scrollToBottomForce} 负责，这里只兜
   * 历史 / 对账这类整体替换进来的提问。</p>
   */
  watch(displayedMessages, (newMsgs) => {
    if (isLoadingMoreHistory.value) return;
    if (!newMsgs || newMsgs.length === 0) return;
    const firstId = newMsgs[0]?.id;
    const lastId = newMsgs[newMsgs.length - 1]?.id;
    // 最后一条没变、第一条变了 ⇒ 是触顶拉历史前置插入，绝不滚到底部。
    if (lastKnownLastMsgId.value && lastId === lastKnownLastMsgId.value && firstId !== lastKnownFirstMsgId.value) {
      lastKnownFirstMsgId.value = firstId;
      return;
    }
    const isNewMessageAdded = lastKnownLastMsgId.value !== lastId;
    lastKnownFirstMsgId.value = firstId;
    lastKnownLastMsgId.value = lastId;
    if (isNewMessageAdded && newMsgs[newMsgs.length - 1]?.role === 'user') {
      scrollToBottomForce();
    } else {
      scrollToBottomIfAuto();
    }
  });

  // ---------- 右侧提问历史刻度轨道定位 ----------
  /**
   * 右侧刻度轨道大纲跳转的当前高亮消息 ID。
   * 谁置位：handleJumpToUserMessage 点击提问历史条目时置位；
   * 谁清除：切换会话、清空高亮或卸载时清除；
   * 清不掉会怎样：仅保留单条用户气泡的高亮描边，不阻断任何操作。
   */
  const outlineHighlightId = ref<string | null>(null);
  let outlineLocateVersion = 0;
  const clearOutlineHighlight = (): void => {
    outlineLocateVersion++;
    outlineHighlightId.value = null;
  };

  watch(activeId, (nextId, prevId) => {
    if (nextId !== prevId) {
      clearOutlineHighlight();
    }
  });

  /** 当前会话内已落库的用户消息条数（用于右侧提问刻度轨道感知新增与回滚）。 */
  const userMessageRevision = computed<number>(() => {
    let count = 0;
    for (const msg of displayedMessages.value) {
      if (msg.role === 'user' && msg.serverMessageId != null) count++;
    }
    return count;
  });

  /** 从右侧提问历史轨道点击条目，精准滚动定位并高亮对应用户消息（跨页自动补拉）。 */
  const handleJumpToUserMessage = async (messageId: string): Promise<void> => {
    const sid = activeId.value ? String(activeId.value) : '';
    if (!sid || !messageId) return;
    const version = ++outlineLocateVersion;
    outlineHighlightId.value = messageId;
    await locateSessionMessage({
      sessionId: sid,
      targetMessageId: messageId,
      localSessions: sessions,
      localActiveId: activeId,
      currentActiveSession: current,
      messagesContainerRef,
      disableAutoScroll,
      isCurrent: () => version === outlineLocateVersion,
    });
  };

  // ---------- 历史分页与回查 ----------
  const {
    isLoadingMoreHistory,
    historyLoadError,
    handleLoadMoreHistory,
    handleRetryLoadMoreHistory,
    reconcileSessionAfterStream,
    invalidateReconcile,
    seedContextUsageFromTree,
  } = useChatHistory({
    currentActiveSession: current,
    localSessions: sessions,
    messagesContainerRef,
    scheduleTimeout,
    reconcileSubSessions: ext.reconcileSubSessions,
  });

  // ---------- 事件路由与流 ----------
  const streamHealthState = ref<StreamHealthState>('IDLE');
  const streamRouter = new StreamSessionRouter({
    onScrollFollow: () => scrollToBottomIfAuto(),
    onContextUsageUpdate: (sessionId, usage) => chatSessionStore.setContextUsage(sessionId, usage),
    onResolveCard: toolCallId => chatApi.fetchToolCall(toolCallId),
    onSubSessionDiscovered: ext.onSubSessionDiscovered,
    onSubSessionTerminated: ext.onSubSessionTerminated,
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
   * <p>「生成中」由 runStatus 驱动（受理 POST 立刻返回，等 POST 会让界面闪回可发送态）。
   * 事件按 metaData 归属：只有属于当前这条会话的事件改它的运行态。</p>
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
    onBackgroundTaskChanged: (event) => {
      backgroundTasks.onTaskChanged(event);
      ext.onBackgroundTaskEvent?.(event);
    },
    onBackgroundTaskOutput: (event) => { backgroundTasks.onOutput(event); },
    onTerminalOutput: (event) => { streamRouter.consumeTerminalOutput(event); },
    onPendingQueueChanged: ext.onPendingQueueChanged,
    onSessionRenamed: (event) => {
      // 侧栏改名 / 模型回填命名：标题只认库里的事实，把这条会话的标题落回实体。
      const id = String(event.sessionId);
      const session = sessions.value.find(item => String(item.id) === id);
      if (session) session.title = event.name;
    },
    onEvent: (event) => {
      // 用量审计快照不属于聊天状态机（无 turnId、无正文），内核统一收下喂给审计存储，
      // 主视图与分屏的用量审计面板都能实时刷新。
      if (event.type === 'token_audit_snapshot') {
        const session = current.value;
        const fallbackRootId = session ? streamSessionId(session) ?? String(session.id) : null;
        recordTokenAuditSnapshot(event, fallbackRootId);
        return;
      }
      // 其余不属于聊天状态机的事件最早分流（上下文事实）。
      if (ext.consumeEventBeforeDispatch?.(event)) return;
      if (!acceptsChatEvent(current.value, event)) return;
      checklist.onEvent(event);
      streamRouter.dispatch(event);
      // 生命周期事件写回 runStatus：终态也要落回，否则「停止生成」会多挂一拍，
      // 回查失败时更是永远挂着。
      if (isRunStatusEvent(event.type) || isTerminalEvent(event.type)) applyRunStatusFromEvent(event);
      ext.onEventAfterDispatch?.(event);
    },
    onConnectionClosed: (sessionId) => {
      void backgroundTasks.refresh();
      void checklist.refresh();
      ext.onStreamSettled?.(sessionId, 'closed');
      // 掉线也可能意味着「终态事件没收到」：回读权威状态并对齐历史。
      void reconcileSessionAfterStream(sessionId);
    },
    onResubscribed: (sessionId) => {
      // 断线期间后端不补发事件：重连成功是唯一能对齐缺口的时机。
      void backgroundTasks.refresh();
      void checklist.refresh();
      ext.onStreamSettled?.(sessionId, 'resubscribed');
      void reconcileSessionAfterStream(sessionId);
    },
    onHealthChange: (_sessionId, state) => { streamHealthState.value = state; },
    scheduleRetry: (handler, delayMs) => scheduleTimeout(handler, delayMs),
    cancelRetry: timerId => cancelScheduledTimeout(timerId),
  });

  /**
   * 确保该会话已订阅且就绪（收到 READY）：发送前的硬前置。
   *
   * <p>{@code timeoutMs} 必须保留：预期入队时 {@link useChatSending} 只传 300ms 短超时，
   * 写死长超时会让空闲态的入队路径白白多卡几秒。</p>
   */
  const ensureSubscribed = async (
    sessionId: string,
    timeoutMs = SUBSCRIBE_READY_TIMEOUT_MS,
  ): Promise<boolean> => {
    if (!isPersistedSessionId(sessionId)) return false;
    // 连接键必须是根会话 id：按子会话 id 另开一条会让同一事件被双投。
    const session = current.value;
    const rootId = session && String(session.id) === String(sessionId)
      ? streamSessionId(session) ?? String(sessionId)
      : String(sessionId);
    // 「发送前确保连接在」是使用前提、不是新增使用者：走 ensure（不计数），
    // 用 acquire 会让引用计数随发送次数单调增长，切走会话时归不了零 → 连接永远释放不掉。
    sessionEventStream.ensure(rootId);
    return sessionEventStream.waitUntilReady(rootId, timeoutMs);
  };

  const reconnectStream = (): void => { sessionEventStream.reconnect(); };

  /** 订阅生命周期：连接键变化就释放旧连接并回查对齐。 */
  const subscribeRootId = computed<string | null>(() => {
    const session = current.value;
    if (!session) return null;
    return streamSessionId(session);
  });

  watch(
    subscribeRootId,
    (rootId, previousRootId) => {
      if (previousRootId && previousRootId !== rootId) {
        sessionEventStream.release(previousRootId);
      }
      if (!rootId) return;
      sessionEventStream.acquire(rootId);
      // 「进入会话」无条件回查：进入之前跑完的那一轮没有观众，这是唯一对齐入口。
      invalidateReconcile();
      void reconcileSessionAfterStream(rootId);
    },
    {immediate: true},
  );

  /**
   * 执行状态变化：作废在途回查响应（它们属于旧状态的世界），并在落回挂起或空闲态时对齐一次。
   *
   * <p><b>终态 / 挂起的回查只由这里发起</b>：事件把 runStatus 推到 SUSPENDED / IDLE，本监听就是那一次对齐。
   * 注意不能用 {@code isSessionRunning} 提前返回 —— 它把 SUSPENDED 也算作运行中，会导致挂起时漏掉回查。</p>
   */
  watch(
    () => current.value?.runStatus,
    (status, previous) => {
      if (status === previous) return;
      invalidateReconcile();
      if (!status || status === 'RUNNING') return;
      // 仅在真正落回 IDLE 终态时释放浏览器控制权与标签归属；
      // SUSPENDED 是等待人工介入（如 browser_wait_user / require_choice），必须保留控制态与归属。
      if (status === 'IDLE') {
        ext.onLeaveRunning?.();
      }
      const owner = current.value?.id ?? null;
      if (owner) void reconcileSessionAfterStream(String(owner));
    },
  );

  // ---------- 发送 ----------
  /**
   * 本次发送是否推了乐观气泡：受理被拒时用它决定要不要把最后一条未绑定轮次的提问标成「未发送」。
   *
   * <p>由调用方的发送编排置位与清除（{@link setOptimisticSend}）：入队路径没有乐观气泡，
   * 标了就是把一条不属于本次发送的提问打成未发送。</p>
   */
  let hasOptimisticSend = false;
  const setOptimisticSend = (active: boolean): void => { hasOptimisticSend = active; };

  const sending = useChatSending({
    currentActiveSession: current,
    ensureSubscribed,
    reconnectStream,
    reconcileSessionAfterStream: sessionId => reconcileSessionAfterStream(sessionId),
    // 发送链路只接强制贴底：条件吸底留给流式增量的 onScrollFollow。
    scrollToBottomForce,
    // 受理被拒 ⇒ 本地那条乐观气泡后端并不存在，必须打上「未发送」；
    // 同时回读权威 runStatus，否则界面会停在错误的执行态。
    onSendFailure: (sessionId) => {
      if (hasOptimisticSend && String(current.value?.id) === sessionId) {
        streamRouter.markUserMessageUnsent();
      }
      if (isPersistedSessionId(sessionId)) void reconcileSessionAfterStream(sessionId);
    },
  });

  /**
   * 撤掉一条本地乐观提问（受理回执是「待发送」、或用户取消后命令没发出去时用）。
   */
  const dropOptimisticMessage = (session: ChatSession, message: ChatMessage): void => {
    const index = session.messages.findIndex(item => item.id === message.id);
    if (index >= 0) session.messages.splice(index, 1);
  };

  /**
   * 重发 / 编辑并重发 / 暂停态恢复。
   *
   * <p>命令会话 id 取自本内核当前那条会话，不读任何外部「当前会话」。</p>
   */
  const executionControls = useChatExecutionControls({
    session: current,
    isSubmitting: computed(() => sending.isSubmitting.value),
    isExternalAgent: computed(() => options.isExternalAgent?.value === true),
    ensureSubscribed,
    reconcile: reconcileSessionAfterStream,
    onResendAccepted: (session) => {
      if (current.value?.id !== session.id) return;
      invalidateReconcile();
      streamRouter.bindRootSession(null);
      streamRouter.bindRootSession(session);
    },
  });

  /** 暂停态输入区的恢复动作条：挂起且无待审批卡片时才出现。 */
  const pausedActions = computed(() => executionControls.paused.value
    ? {resuming: executionControls.isResuming.value, resume: executionControls.resume}
    : null);

  /** 执行中输入区的暂停动作：只有可交互暂停的运行中执行才给（定时任务会话不给，后端会拒）。 */
  const pauseControl = computed(() => executionControls.canPause.value
    ? {pausing: executionControls.isPausing.value, pause: executionControls.pause}
    : null);

  /** 上传草稿图片：字节落在本会话的草稿里。 */
  const uploadImage = (file: File) => draft.uploadImage(file);
  /** 删本会话的草稿图片（只改引用不删字节，额度会被孤儿文件占着）。 */
  const deleteImage = (imageId: string) => draft.deleteImage(imageId);
  /** 上传文档/文本附件：字节落在本会话的附件目录里。 */
  const uploadAttachment = (file: File, sourcePath?: string) => draft.uploadAttachment(file, sourcePath);

  // ---------- 手工压缩（/compact）与导出（/export） ----------
  /**
   * 手工压缩在途的会话 id（null = 没有压缩在跑）。
   *
   * <p>按会话记录而不是布尔值：压缩是几十秒级的模型调用，期间用户完全可能切到别的会话，
   * 布尔值会把「别的会话在压」显示成「当前会话在压」，还会让当前会话的输入被莫名禁用。</p>
   */
  const compactingSessionId = ref<string | number | null>(null);
  const isCompacting = computed(() => compactingSessionId.value != null
    && String(compactingSessionId.value) === String(current.value?.id ?? ''));

  /**
   * 手工压缩当前会话上下文（输入栏 `/compact`）。
   *
   * <p>主视图、分屏与侧栏共用同一套逻辑：后端返回最新用量与重算后的审计，当场写回
   * {@code chatSessionStore} 与审计存储，拒绝理由按业务异常原样透出。</p>
   */
  const handleCompactContext = async (): Promise<void> => {
    const session = current.value;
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

  /** 快捷指令 `/export`：导出当前会话为 Markdown，落盘走统一的用户文件保存通道。 */
  const handleExportSession = async (): Promise<void> => {
    const session = current.value;
    const exported = displayedMessages.value;
    if (!session || exported.length === 0) {
      void notice(t('chat.view.nothingToExport'));
      return;
    }
    const markdown = buildSessionMarkdown(session.title, exported);
    const saved = await saveUserFile(
      new Blob([markdown], {type: 'text/markdown;charset=utf-8'}),
      `${session.title || t('chatExport.defaultTitle')}.md`,
      'markdown',
    );
    if (saved.outcome === 'canceled') return;
    if (saved.outcome === 'failed') {
      void notice(saved.error || t('chat.view.exportFailed'));
      return;
    }
    const path = saved.path;
    if (!path) {
      // Web 端没有本机落盘路径可指，只报一句结果。
      void notice(t('chat.view.exportDone'));
      return;
    }
    void confirm({
      type: 'success',
      title: t('chat.view.exportDone'),
      content: t('chat.view.exportPath', {path}),
      confirmText: t('chat.view.exportReveal'),
      cancelText: t('common.close'),
    }).then(reveal => {
      if (reveal) void revealFileInFolder(path);
    });
  };

  // ---------- 卡片决策（人工在环：审批 / 多选） ----------
  /**
   * 用决策回执携带的权威 VO 就地更新卡片。
   *
   * <p><b>根会话与子会话一起扫</b>：子会话抽屉里的审批 / 多选卡片同样是本地实体上的 promptCards，
   * 只扫根会话会让抽屉里的卡片决策后不刷新。请求失败时绝不走到这里 ——
   * 卡片状态一律以回执与后续事件为准。</p>
   */
  const applyCardReceipt = (receipt: ToolCallDecisionReceipt): void => {
    const updated = receipt?.toolCall;
    if (!updated || updated.id == null) return;
    const updatedId = String(updated.id);
    for (const session of sessions.value) {
      for (const target of [session, ...(session.subSessions ?? [])]) {
        for (const message of target.messages ?? []) {
          if (!message.promptCards?.length) continue;
          const index = message.promptCards.findIndex(card => String(card.id) === updatedId);
          if (index >= 0) message.promptCards[index] = updated;
        }
      }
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

  onBeforeUnmount(() => {
    // 先作废在途回查与定位，再断流：否则卸载后到达的响应仍会写回已销毁的状态。
    outlineLocateVersion++;
    invalidateReconcile();
    sessionEventStream.close();
    streamRouter.flushAll();
    streamRouter.dispose();
    sending.abortInFlight();
    pendingTimers.forEach(timerId => window.clearTimeout(timerId));
    pendingTimers.clear();
  });

  return {
    // 会话与展示
    current,
    messages,
    displayedMessages,
    messageTurnMap,
    lastAssistantIndex,
    lastTurnId,
    lastTurnFileEditCount,
    contextUsage,
    // 任务进度
    backgroundTasks,
    checklist,
    subAgents,
    executing,
    // 草稿
    draft,
    saveDraftNow: draft.saveNow,
    uploadImage,
    deleteImage,
    uploadAttachment,
    // 滚动
    shouldAutoScroll,
    isNearBottom,
    handleMessagesScroll,
    handleMessagesWheel,
    handleTouchStart,
    handleTouchMove,
    scrollToBottomForce,
    scrollToInitialAnchor,
    disableAutoScroll,
    handleScrollToBottomClick,
    resetScrollAnchors,
    // 提问历史刻度轨道定位
    outlineHighlightId,
    userMessageRevision,
    clearOutlineHighlight,
    handleJumpToUserMessage,
    // 历史
    isLoadingMoreHistory,
    historyLoadError,
    handleLoadMoreHistory,
    handleRetryLoadMoreHistory,
    reconcileSessionAfterStream,
    invalidateReconcile,
    seedContextUsageFromTree,
    // 事件流
    streamHealthState,
    streamRouter,
    ensureSubscribed,
    reconnectStream,
    // 发送
    sending,
    isSending: sending.isSending,
    isSubmitting: sending.isSubmitting,
    sendFailureNotice: sending.sendFailureNotice,
    dismissSendFailure: sending.dismissSendFailure,
    handleStopGeneration: sending.handleStopGeneration,
    setOptimisticSend,
    dropOptimisticMessage,
    // 消息动作与卡片决策
    executionControls,
    pausedActions,
    pauseControl,
    isCompacting,
    handleCompactContext,
    handleExportSession,
    decideToolCall,
    answerChoices,
  };
}
