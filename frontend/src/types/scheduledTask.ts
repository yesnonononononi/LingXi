export type ScheduledTaskPermissionMode = 'READ_ONLY_REVIEW' | 'DELEGATED_APPROVAL' | 'FULL_ACCESS';

export type ScheduledTaskStatus = 'ACTIVE' | 'RUNNING' | 'PAUSED' | 'COMPLETED';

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
  attachments: ScheduledTaskAttachment[];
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
