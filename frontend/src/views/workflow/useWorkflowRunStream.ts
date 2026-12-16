import {computed, onBeforeUnmount, ref, watch, type ComputedRef, type Ref} from 'vue';
import {chatApi} from '../../services/chat';
import {readSseStream} from '../../services/sse';
import {WorkflowAPI} from '../../services/workflow';
import {toAgentEvent} from '../chat/agentEventNarrowing';
import {TurnStreamReducer} from '../chat/turnStreamReducer';
import type {StreamHealthState} from '../chat/sessionEventStream';
import type {AgentEvent, EventMetaData} from '../../types/Event';
import type {ChatMessage, SubSessionVO} from '../../types/chat';
import type {WorkflowId} from '../../types/workflow';
import {
  applyWorkflowJudgeNotice,
  isWorkflowEventName,
  readWorkflowEventNotice,
  type WorkflowJudgeRecordsByRun,
  type WorkflowNodeJudgeRecord,
} from '../../types/workflowEvent';
import {TERMINAL_OUTPUT, readTerminalOutput} from '../../types/terminalOutput';

/** 掉线后重挂的最大尝试次数（有界，避免无限重连）。 */
const MAX_RECONNECT_ATTEMPTS = 5;
/** 掉线后重挂的间隔（毫秒）。 */
const RECONNECT_DELAY_MS = 1000;
/** 传输层信号事件名（后端 `SseEventPublisher` 的 SignalEvent）。 */
const SIGNAL_READY = 'READY';
const SIGNAL_HEARTBEAT = 'HEARTBEAT';

export interface UseWorkflowRunStreamOptions {
  /** 当前激活运行 id；null 时断开事件流 */
  runId: ComputedRef<WorkflowId | null>;
}

export interface WorkflowRunStreamState {
  /** 当前流所属的运行 id（与 useWorkflowRunStream 入参同源，供轨迹数据源使用） */
  runId: ComputedRef<WorkflowId | null>;
  /** 运行态快照对账信号：每收到一条运行态通知就自增 */
  revision: Ref<number>;
  /** 当前激活运行的裁判实时轨迹（nodeRunId -> 裁判轨迹列表） */
  judgeRecords: ComputedRef<Record<string, WorkflowNodeJudgeRecord[]>>;
  /** 事件流健康状态：供节点检查器呈现「连接失败」并给出重连入口 */
  healthState: Ref<StreamHealthState>;
  /** 按 id 解析节点轨迹容器（实时帧与分页历史写进同一份 messages） */
  findSubSession: (subSessionId: string | number) => SubSessionVO | null;
  /** 本地缺节点子会话元数据时的补齐入口（按会话树口径按需查询） */
  ensureSubSession: (subSessionId: string | number) => Promise<SubSessionVO | null>;
  /** 显式重挂当前事件流 */
  reconnect: () => void;
}

/**
 * 单条工作流运行的独立事件流（`GET /workflow-runs/{runId}/events`）。
 *
 * <p>与聊天会话流同构但物理隔离：不经过 `StreamSessionRouter`，也不触碰任何 `localSessions`。
 * 事件按归属节点子会话分发给各自的 {@link TurnStreamReducer}；运行态通知只计数与归档裁判轨迹 ——
 * 权威状态永远是 HTTP 快照。</p>
 */
export function useWorkflowRunStream(options: UseWorkflowRunStreamOptions): WorkflowRunStreamState {
  const {runId} = options;

  const revision = ref(0);
  const healthState = ref<StreamHealthState>('IDLE');
  const judgeStore = ref<WorkflowJudgeRecordsByRun>({});
  /** 节点子会话容器：键 = 子会话 id。 */
  const nodeSessions = ref<Map<string, SubSessionVO>>(new Map());
  /** 每个节点子会话的实时帧 reducer（释放时须 dispose）。 */
  const reducers = new Map<string, TurnStreamReducer>();

  let controller: AbortController | null = null;
  let retryTimer: number | null = null;
  let attempts = 0;
  let everReady = false;

  const judgeRecords = computed<Record<string, WorkflowNodeJudgeRecord[]>>(() => {
    const id = runId.value;
    if (!id) return {};
    return judgeStore.value[id] ?? {};
  });

  /** 读取指定节点子会话「当前」的消息数组（每次现查，避免持有已被替换的旧数组）。 */
  const resolveMessages = (sessionId: string): ChatMessage[] => {
    const sub = nodeSessions.value.get(sessionId);
    if (!sub) return [];
    if (!sub.messages) sub.messages = [];
    return sub.messages;
  };

  /** 取（或建）指定节点子会话的实时 reducer。 */
  const reducerOf = (sessionId: string): TurnStreamReducer => {
    const existing = reducers.get(sessionId);
    if (existing) return existing;
    const reducer = new TurnStreamReducer(() => resolveMessages(sessionId), {
      sessionId,
      onResolveCard: toolCallId => chatApi.fetchToolCall(toolCallId),
      scheduleCardRetry: (handler, delayMs) => Number(globalThis.setTimeout(handler, delayMs)),
      cancelCardRetry: timerId => globalThis.clearTimeout(timerId),
    });
    reducers.set(sessionId, reducer);
    return reducer;
  };

  /** 取（或建）节点子会话容器：名称与 agent 身份来自事件元数据。 */
  const ensureContainer = (subSessionId: string, meta?: EventMetaData): SubSessionVO => {
    let sub = nodeSessions.value.get(subSessionId);
    if (!sub) {
      sub = {
        id: subSessionId,
        rootSessionId: runId.value ?? undefined,
        name: meta?.agentName ?? '',
        agentId: meta?.agentId,
        agentName: meta?.agentName,
        source: 'WORKFLOW',
        runStatus: 'RUNNING',
        isPinned: false,
        messages: [],
      };
      nodeSessions.value.set(subSessionId, sub);
    }
    if (!sub.messages) sub.messages = [];
    return sub;
  };

  const findSubSession = (subSessionId: string | number): SubSessionVO | null =>
    nodeSessions.value.get(String(subSessionId)) ?? null;

  const ensureSubSession = async (subSessionId: string | number): Promise<SubSessionVO | null> => {
    const key = String(subSessionId);
    const existing = nodeSessions.value.get(key);
    if (existing) return existing;
    try {
      const res = await chatApi.fetchSessionTree(key);
      if (!res.ok) return null;
      // 节点子会话以 runId 为根：一次树查询顺手把同一运行的兄弟节点一并收进容器
      for (const sub of res.data.subSessions ?? []) {
        if (!sub?.id) continue;
        const id = String(sub.id);
        if (nodeSessions.value.has(id)) continue;
        nodeSessions.value.set(id, {...sub, messages: sub.messages ?? []});
      }
      return nodeSessions.value.get(key) ?? null;
    } catch (err) {
      console.warn('[useWorkflowRunStream] 补齐节点子会话元数据失败:', err);
      return null;
    }
  };

  /** 同步节点子会话容器的运行态（只更新展示态；权威状态仍回查快照）。 */
  const syncContainerLifecycle = (sessionId: string, event: AgentEvent): void => {
    const sub = nodeSessions.value.get(sessionId);
    if (!sub) return;
    switch (event.type) {
      case 'EXECUTION_STARTED':
        sub.runStatus = 'RUNNING';
        break;
      case 'EXECUTION_SUSPENDED':
        sub.runStatus = 'SUSPENDED';
        break;
      case 'EXECUTION_RESUME':
        sub.runStatus = 'RUNNING';
        break;
      case 'EXECUTION_COMPLETED':
        sub.runStatus = 'IDLE';
        sub.lastOutcome = 'COMPLETED';
        break;
      case 'EXECUTION_FAILED':
        sub.runStatus = 'IDLE';
        sub.lastOutcome = 'FAILED';
        break;
      case 'EXECUTION_CANCELLED':
        sub.runStatus = 'IDLE';
        sub.lastOutcome = 'CANCELLED';
        break;
      default:
        break;
    }
  };

  /** 事件的归属子会话 id：框架事件取 metaData.sessionId，块视图事件取载荷顶层 sessionId。 */
  const ownerSessionIdOf = (event: AgentEvent): string | null => {
    const meta = event.metaData;
    if (meta?.sessionId) return String(meta.sessionId);
    const topLevel = (event as {sessionId?: unknown}).sessionId;
    if (topLevel !== undefined && topLevel !== null && String(topLevel) !== '') return String(topLevel);
    return null;
  };

  /** 消费一帧：先按事件名拦下传输层信号与工作流运行态通知，其余交给节点轨迹 reducer。 */
  const consumeFrame = (expect: AbortController, eventName: string, data: unknown): void => {
    if (controller !== expect) return;

    if (eventName === SIGNAL_READY) {
      // 重挂成功后服务端不补发断线期间的事件，只能靠自增对账信号重拉快照对齐。
      if (everReady) revision.value += 1;
      everReady = true;
      attempts = 0;
      healthState.value = 'READY';
      return;
    }
    if (eventName === SIGNAL_HEARTBEAT) return;

    if (isWorkflowEventName(eventName)) {
      const notice = readWorkflowEventNotice(eventName, data);
      if (notice) {
        judgeStore.value = applyWorkflowJudgeNotice(judgeStore.value, notice);
        revision.value += 1;
      }
      return;
    }

    if (eventName === TERMINAL_OUTPUT) {
      const terminalEvent = readTerminalOutput(data);
      if (terminalEvent) {
        reducers.forEach(reducer => reducer.consumeTerminalOutput(terminalEvent));
      }
      return;
    }

    const narrowed = toAgentEvent({event: eventName, data, raw: ''});
    const event = narrowed?.data;
    if (!event) return;

    const ownerId = ownerSessionIdOf(event);
    // 事件没有归属子会话时没有可写的轨迹数组：运行级事件本身已由 workflow.* 通知覆盖。
    if (!ownerId) return;
    ensureContainer(ownerId, event.metaData);
    reducerOf(ownerId).consume(event);
    syncContainerLifecycle(ownerId, event);
  };

  const clearRetryTimer = (): void => {
    if (retryTimer !== null) {
      globalThis.clearTimeout(retryTimer);
      retryTimer = null;
    }
  };

  /** 释放全部节点轨迹 reducer（其待重试的建卡定时器一并取消）。 */
  const disposeReducers = (): void => {
    reducers.forEach(reducer => reducer.dispose());
    reducers.clear();
  };

  /** 断开当前事件流（不重挂）。 */
  const close = (): void => {
    clearRetryTimer();
    const active = controller;
    controller = null;
    active?.abort();
    if (healthState.value !== 'FAILED') healthState.value = 'IDLE';
  };

  const scheduleReconnect = (): void => {
    const target = runId.value;
    if (!target) return;
    if (attempts >= MAX_RECONNECT_ATTEMPTS) {
      console.warn('[useWorkflowRunStream] 运行事件流重挂已达上限，停止重连:', target);
      healthState.value = 'FAILED';
      return;
    }
    attempts += 1;
    clearRetryTimer();
    retryTimer = globalThis.setTimeout(() => {
      retryTimer = null;
      if (!runId.value || controller) return;
      openFor(runId.value);
    }, RECONNECT_DELAY_MS);
  };

  /** 连接已断（主动释放除外）：立即按快照对账补齐缺口，并排队重挂。 */
  const handleDrop = (expect: AbortController): void => {
    if (controller !== expect) return;
    controller = null;
    if (healthState.value !== 'FAILED') healthState.value = 'RECONNECTING';
    revision.value += 1;
    scheduleReconnect();
  };

  const openFor = (target: WorkflowId): void => {
    const abort = new AbortController();
    controller = abort;
    healthState.value = everReady ? 'RECONNECTING' : 'CONNECTING';
    void (async () => {
      let response: Response;
      try {
        response = await WorkflowAPI.subscribeRunEvents(target, abort.signal);
      } catch (err) {
        if (abort.signal.aborted) return;
        console.warn('[useWorkflowRunStream] 建立运行事件流失败:', err);
        handleDrop(abort);
        return;
      }
      if (controller !== abort) return;
      await readSseStream(response, {
        signal: abort.signal,
        onEvent: raw => consumeFrame(abort, raw.event, raw.data),
      });
      handleDrop(abort);
    })();
  };

  const reconnect = (): void => {
    const target = runId.value;
    if (!target) return;
    attempts = 0;
    close();
    openFor(target);
  };

  // 切换激活运行即换流：旧运行的轨迹容器与 reducer 一并作废，避免跨运行残影。
  watch(runId, (next) => {
    close();
    disposeReducers();
    nodeSessions.value = new Map();
    attempts = 0;
    everReady = false;
    if (next) openFor(next);
  }, {immediate: true});

  onBeforeUnmount(() => {
    close();
    disposeReducers();
  });

  return {runId, revision, judgeRecords, healthState, findSubSession, ensureSubSession, reconnect};
}
