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

export interface ScheduledTaskVO {
  id: string;
  title?: string | null;
  inputText: string;
  /** 每次触发自动携带的图片；后端可能给出 null，故按可选处理。 */
  attachments?: ScheduledTaskAttachment[] | null;
  modelId?: string | null;
  agentId?: string | null;
  workspaceId?: string | null;
  permissionMode: ScheduledTaskPermissionMode;
  intervalMs: number;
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
  workspaceId?: string | null;
  permissionMode: ScheduledTaskPermissionMode;
  intervalMs: number;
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
