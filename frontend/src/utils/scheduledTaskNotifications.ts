import type {
  ScheduledTaskNotificationEvent,
  ScheduledTaskNotificationPhase,
} from '../types/scheduledTask';

/** 定时任务全局通知卡片。 */
export interface ScheduledTaskNoticeCard {
  id: string;
  taskId: string;
  taskTitle: string;
  sessionId: string | null;
  executionId: string;
  phase: ScheduledTaskNotificationPhase;
  summary: string;
  nextRunAt: string | null;
  createdAt: number;
}

export const DEFAULT_SCHEDULED_NOTICE_TTL_MS = 20_000;
export const DEFAULT_SCHEDULED_NOTICE_LIMIT = 3;

const VALID_PHASES: ReadonlySet<string> = new Set([
  'STARTED',
  'SUCCEEDED',
  'FAILED',
  'RETRY_SCHEDULED',
  'CANCELLED',
]);

/** 把应用级 SSE 的 SCHEDULED_TASK 载荷转换为通知卡片；非法载荷返回 null。 */
export function toScheduledTaskNoticeCard(
  event: Partial<ScheduledTaskNotificationEvent> | null | undefined,
  now: number = Date.now(),
): ScheduledTaskNoticeCard | null {
  if (!event || !event.taskId || !event.phase || !VALID_PHASES.has(event.phase)) {
    return null;
  }
  const executionId = String(event.executionId ?? '');
  const id = event.eventId && event.eventId.trim()
    ? event.eventId.trim()
    : `${event.taskId}:${executionId}:${event.phase}`;
  return {
    id,
    taskId: String(event.taskId),
    taskTitle: event.taskTitle?.trim() || `#${event.taskId}`,
    sessionId: event.sessionId ? String(event.sessionId) : null,
    executionId,
    phase: event.phase as ScheduledTaskNotificationPhase,
    summary: event.summary?.trim() || '',
    nextRunAt: event.nextRunAt ?? null,
    createdAt: now,
  };
}

/** 定时任务通知队列：按 eventId 去重、限长淘汰、按寿命过期。 */
export class ScheduledTaskNoticeFeed {
  private items: ScheduledTaskNoticeCard[] = [];
  private readonly limit: number;

  constructor(limit: number = DEFAULT_SCHEDULED_NOTICE_LIMIT) {
    this.limit = Math.max(1, Math.floor(limit));
  }

  push(card: ScheduledTaskNoticeCard): boolean {
    if (this.items.some(item => item.id === card.id)) return false;
    this.items = [...this.items, card];
    while (this.items.length > this.limit) this.items.shift();
    return true;
  }

  dismiss(id: string): void {
    this.items = this.items.filter(item => item.id !== id);
  }

  expire(now: number, ttlMs: number = DEFAULT_SCHEDULED_NOTICE_TTL_MS): void {
    this.items = this.items.filter(item => now - item.createdAt < ttlMs);
  }

  clear(): void {
    this.items = [];
  }

  /**
   * 返回副本：直接交内部数组的话，调用方 `push`/`splice` 会绕过 limit 与去重规则，
   * 「队列不变式只有这个类知道」这件事就守不住了。
   */
  list(): ScheduledTaskNoticeCard[] {
    return [...this.items];
  }
}
