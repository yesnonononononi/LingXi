/**
 * 工作流运行态的实时事件（后端 `AgentFlowEventPublisher`，走会话既有业务事件通道）。
 *
 * <p>载荷只带运行指针（`runId` 等），不带节点正文 —— 它们是「该回查权威快照了」的通知。
 * 界面收到后一律重新拉 `GET /workflow-runs?sessionId=` 与 `GET /workflow-runs/{runId}/nodes`
 * 对账，**不把事件当状态真源**。</p>
 *
 * <p>后端现有事件名：`workflow.run.started` / `workflow.node.started` / `workflow.node.suspended` /
 * `workflow.node.resumed` / `workflow.node.finished` / `workflow.judge.started` /
 * `workflow.judge.finished` / `workflow.edge.routed` / `workflow.run.suspended` /
 * `workflow.run.resumed` / `workflow.run.finished`。判据收起成「前缀一致」这一条：新增同类事件
 * （如挂起/恢复/裁判）不必逐个登记也不会被当成未知事件静默丢掉。</p>
 */
export const WORKFLOW_EVENT_PREFIX = 'workflow.';
export const WORKFLOW_JUDGE_STARTED = 'workflow.judge.started';
export const WORKFLOW_JUDGE_FINISHED = 'workflow.judge.finished';
export const WORKFLOW_NODE_FINISHED = 'workflow.node.finished';
export const WORKFLOW_NODE_SUSPENDED = 'workflow.node.suspended';
export const WORKFLOW_RUN_FINISHED = 'workflow.run.finished';

/** 裁判单次审查的结论枚举（后端 `AgentFlowEventPublisher.JudgePayload#outcome`）。 */
export type WorkflowJudgeOutcome = 'PASSED' | 'FAILED' | 'FAULT';

/** 裁判开始 / 结束事件载荷（后端 `AgentFlowEventPublisher.JudgePayload`）。 */
export interface WorkflowJudgeEventPayload {
  runId: string;
  nodeRunId: string;
  templateNodeId: string | null;
  title: string;
  execCount: number;
  attempt: number;
  outcome: WorkflowJudgeOutcome | null;
  reason: string | null;
  durationMs: string | null;
}

/** 前端会话内存里归档的单条实时裁判轨迹（本次会话事件驱动，刷新后待审计表补齐）。 */
export interface WorkflowNodeJudgeRecord {
  execCount: number;
  attempt: number;
  state: 'JUDGING' | 'FINISHED';
  outcome: WorkflowJudgeOutcome | null;
  reason: string | null;
  durationMs: string | null;
}

/** 按 `runId -> nodeRunId -> 裁判轨迹列表` 归档。 */
export type WorkflowJudgeRecordsByRun = Record<string, Record<string, WorkflowNodeJudgeRecord[]>>;

/** 一次运行态变化通知：界面只需要知道「哪条运行变了」以及可选的裁判过程载荷。 */
export interface WorkflowEventNotice {
  /** 事件名（后端原样下发） */
  type: string;
  /** 归属运行实例 id（后端 `Long`，线上为十进制字符串） */
  runId: string;
  /** 节点级事件附带的节点运行行 id */
  nodeRunId?: string;
  /** `workflow.judge.*` 事件附带的裁判过程详情 */
  judge?: WorkflowJudgeEventPayload;
}

/**
 * 事件名是否为工作流运行态事件。
 *
 * @param eventName SSE 事件名
 * @returns true = 该帧属于工作流运行态
 */
export function isWorkflowEventName(eventName: string): boolean {
  return eventName.startsWith(WORKFLOW_EVENT_PREFIX);
}

const VALID_JUDGE_OUTCOMES = new Set<string>(['PASSED', 'FAILED', 'FAULT']);

function readPositiveInt(value: unknown, fallback: number): number {
  if (typeof value === 'number' && Number.isFinite(value) && value >= 1) {
    return Math.trunc(value);
  }
  return fallback;
}

function readDurationString(value: unknown): string | null {
  if (typeof value === 'string' && value !== '') return value;
  if (typeof value === 'number' && Number.isFinite(value) && value >= 0) return String(Math.trunc(value));
  return null;
}

function readJudgePayload(raw: Record<string, unknown>, runId: string, nodeRunId: string): WorkflowJudgeEventPayload {
  const outcomeRaw = raw.outcome;
  const outcome = typeof outcomeRaw === 'string' && VALID_JUDGE_OUTCOMES.has(outcomeRaw)
    ? (outcomeRaw as WorkflowJudgeOutcome)
    : null;
  const templateNodeId = typeof raw.templateNodeId === 'string' && raw.templateNodeId !== ''
    ? raw.templateNodeId
    : null;
  const title = typeof raw.title === 'string' ? raw.title : '';
  const reason = typeof raw.reason === 'string' && raw.reason !== '' ? raw.reason : null;
  return {
    runId,
    nodeRunId,
    templateNodeId,
    title,
    execCount: readPositiveInt(raw.execCount, 1),
    attempt: readPositiveInt(raw.attempt, 1),
    outcome,
    reason,
    durationMs: readDurationString(raw.durationMs),
  };
}

/**
 * 校验并归一一条工作流事件通知。
 *
 * <p>普通事件只取 `runId` 驱动快照对账；`workflow.judge.*` 额外解出裁判过程详情供画布与侧栏实时展示。</p>
 *
 * @param eventName SSE 事件名
 * @param value 帧载荷
 * @returns 归一后的通知；不是工作流事件或形状不合法时返回 null
 */
export function readWorkflowEventNotice(eventName: string, value: unknown): WorkflowEventNotice | null {
  if (!isWorkflowEventName(eventName)) return null;
  if (!value || typeof value !== 'object') return null;
  const record = value as Record<string, unknown>;
  const runId = record.runId;
  if (typeof runId !== 'string' || runId === '') return null;
  const nodeRunId = typeof record.nodeRunId === 'string' && record.nodeRunId !== '' ? record.nodeRunId : undefined;
  const notice: WorkflowEventNotice = {type: eventName, runId};
  if (nodeRunId) notice.nodeRunId = nodeRunId;
  if ((eventName === WORKFLOW_JUDGE_STARTED || eventName === WORKFLOW_JUDGE_FINISHED) && nodeRunId) {
    notice.judge = readJudgePayload(record, runId, nodeRunId);
  }
  return notice;
}

function trimRuns(store: WorkflowJudgeRecordsByRun, maxRuns: number): WorkflowJudgeRecordsByRun {
  const keys = Object.keys(store);
  if (keys.length <= maxRuns) return store;
  const trimmed: WorkflowJudgeRecordsByRun = {};
  for (const key of keys.slice(keys.length - maxRuns)) {
    trimmed[key] = store[key];
  }
  return trimmed;
}

function upsertJudgeRecord(
  list: WorkflowNodeJudgeRecord[],
  entry: WorkflowNodeJudgeRecord,
): WorkflowNodeJudgeRecord[] {
  const idx = list.findIndex(item => item.execCount === entry.execCount && item.attempt === entry.attempt);
  if (idx < 0) return [...list, entry];
  const next = list.slice();
  next[idx] = entry;
  return next;
}

function stripJudging(list: WorkflowNodeJudgeRecord[]): WorkflowNodeJudgeRecord[] | null {
  if (!list.some(item => item.state === 'JUDGING')) return null;
  return list.filter(item => item.state !== 'JUDGING');
}

/**
 * 将工作流实时事件合并进前端内存裁判轨迹，并在节点结束/挂起或运行收口时清理未闭合的「审查中」标记。
 *
 * @param store 当前按运行实例归档的裁判记录
 * @param notice 归一后的工作流事件通知
 * @param maxRuns 内存保留的最多运行实例数，避免长会话无限增长
 */
export function applyWorkflowJudgeNotice(
  store: WorkflowJudgeRecordsByRun,
  notice: WorkflowEventNotice,
  maxRuns = 16,
): WorkflowJudgeRecordsByRun {
  if ((notice.type === WORKFLOW_JUDGE_STARTED || notice.type === WORKFLOW_JUDGE_FINISHED) && notice.judge) {
    const judge = notice.judge;
    const entry: WorkflowNodeJudgeRecord = notice.type === WORKFLOW_JUDGE_STARTED
      ? {
          execCount: judge.execCount,
          attempt: judge.attempt,
          state: 'JUDGING',
          outcome: null,
          reason: null,
          durationMs: null,
        }
      : {
          execCount: judge.execCount,
          attempt: judge.attempt,
          state: 'FINISHED',
          outcome: judge.outcome,
          reason: judge.reason,
          durationMs: judge.durationMs,
        };
    const prevRunMap = store[judge.runId] ?? {};
    const nextRunMap: Record<string, WorkflowNodeJudgeRecord[]> = {
      ...prevRunMap,
      [judge.nodeRunId]: upsertJudgeRecord(prevRunMap[judge.nodeRunId] ?? [], entry),
    };
    // 删除再回写，保持最近活跃的 runId 排在末尾以便裁剪最旧 run
    const nextStore: WorkflowJudgeRecordsByRun = {...store};
    delete nextStore[judge.runId];
    nextStore[judge.runId] = nextRunMap;
    return trimRuns(nextStore, Math.max(1, maxRuns));
  }

  const prevRunMap = store[notice.runId];
  if (!prevRunMap) return store;

  if ((notice.type === WORKFLOW_NODE_FINISHED || notice.type === WORKFLOW_NODE_SUSPENDED) && notice.nodeRunId) {
    const existing = prevRunMap[notice.nodeRunId];
    if (!existing) return store;
    const cleaned = stripJudging(existing);
    if (!cleaned) return store;
    return {
      ...store,
      [notice.runId]: {
        ...prevRunMap,
        [notice.nodeRunId]: cleaned,
      },
    };
  }

  if (notice.type === WORKFLOW_RUN_FINISHED) {
    let changed = false;
    const nextRunMap: Record<string, WorkflowNodeJudgeRecord[]> = {};
    for (const [nodeId, list] of Object.entries(prevRunMap)) {
      const cleaned = stripJudging(list);
      if (cleaned) {
        changed = true;
        nextRunMap[nodeId] = cleaned;
      } else {
        nextRunMap[nodeId] = list;
      }
    }
    return changed ? {...store, [notice.runId]: nextRunMap} : store;
  }

  return store;
}
