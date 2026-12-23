/** 调度类型：固定间隔（跑完歇 N 毫秒）/ cron 日历表达式（5 段：分 时 日 月 周）。 */
export type ScheduledTaskScheduleType = 'FIXED_INTERVAL' | 'CRON';

export type ScheduledTaskPermissionMode = 'READ_ONLY_REVIEW' | 'DELEGATED_APPROVAL' | 'FULL_ACCESS';

/** 调度生命周期；「此刻是否在跑」由 {@link ScheduledTaskVO.running} 单独表达。 */
export type ScheduledTaskStatus = 'ACTIVE' | 'PAUSED' | 'COMPLETED';

export type ScheduledTaskRunStatus = 'SUCCEEDED' | 'FAILED' | 'CANCELLED';

export type ScheduledTaskNotificationPhase =
  | 'STARTED'
  | 'SUCCEEDED'
  | 'FAILED'
  | 'RETRY_SCHEDULED'
  | 'CANCELLED';

export interface ScheduledTaskAttachment {
  id: string;
  name: string;
  mime: string;
  size: number;
  relPath: string;
}

/** 任务定义变更动作：界面只需要「刷新列表」，动作码仅用于诊断与将来做局部增量。 */
export type ScheduledTaskChangedAction = 'CREATED' | 'UPDATED' | 'PAUSED' | 'RESUMED' | 'DELETED';

/**
 * 任务定义变更事件（SSE `SCHEDULED_TASK_CHANGED`）。
 *
 * <p>与执行通知分开：执行进度由 {@link ScheduledTaskNotificationEvent} 推，
 * 定义变更（含 Agent 用 create_scheduled_task 建出来的任务）走这里。</p>
 */
export interface ScheduledTaskChangedEvent {
  taskId: string;
  action: ScheduledTaskChangedAction;
  taskTitle?: string | null;
}

export interface ScheduledTaskVO {
  id: string;
  title?: string | null;
  inputText: string;
  /** 每次触发自动携带的图片；后端可能给出 null，故按可选处理。 */
  attachments?: ScheduledTaskAttachment[] | null;
  modelId?: string | null;
  agentId?: string | null;
  /** 工作目录；null 表示未绑定（执行时工作区为 NONE）。 */
  cwd?: string | null;
  permissionMode: ScheduledTaskPermissionMode;
  scheduleType: ScheduledTaskScheduleType;
  /** 固定间隔毫秒；cron 任务为 null。 */
  intervalMs: number | null;
  /** 5 段 cron 表达式；固定间隔任务为 null。 */
  cronExpression?: string | null;
  /** cron 的业务时区标识；固定间隔任务为 null。 */
  timezone?: string | null;
  retryIntervalPercent: number;
  targetSuccessCount?: number | null;
  successCount: number;
  maxConsecutiveRetries: number;
  consecutiveRetryCount: number;
  status: ScheduledTaskStatus;
  /** 本刻是否有一次运行在途；与 {@link status} 可同时成立（运行中暂停）。 */
  running: boolean;
  currentExecutionId?: string | null;
  currentSessionId?: string | null;
  lastRunStatus?: ScheduledTaskRunStatus | null;
  lastSessionId?: string | null;
  lastError?: string | null;
  nextRunAt?: string | null;
  lastStartedAt?: string | null;
  lastFinishedAt?: string | null;
  createdAt: string;
  updatedAt?: string;
}

export interface ScheduledTaskCommand {
  title?: string | null;
  inputText: string;
  modelId?: string | null;
  agentId?: string | null;
  /** 任务的工作目录（空 = 未绑定）；后端只认该字段，不再有 workspaceId。 */
  cwd?: string | null;
  permissionMode: ScheduledTaskPermissionMode;
  scheduleType: ScheduledTaskScheduleType;
  /** 固定间隔毫秒，仅固定间隔调度使用。 */
  intervalMs?: number | null;
  /** 5 段 cron 表达式，仅 cron 调度使用。 */
  cronExpression?: string | null;
  /** cron 的业务时区标识，留空由后端取运行环境时区。 */
  timezone?: string | null;
  retryIntervalPercent: number;
  targetSuccessCount?: number | null;
  maxConsecutiveRetries: number;
  runImmediately?: boolean;
}

export interface ScheduledTaskNotificationEvent {
  eventId: string;
  taskId: string;
  taskTitle: string;
  sessionId?: string | null;
  executionId: string;
  phase: ScheduledTaskNotificationPhase;
  summary: string;
  nextRunAt?: string | null;
  timestamp: number;
}
