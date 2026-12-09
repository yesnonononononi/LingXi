export const BACKGROUND_TASK_CHANGED = 'BACKGROUND_TASK_CHANGED';
/** 输出增量事件：界面按它流式渲染运行中的后台任务，不必反复读快照。 */
export const BACKGROUND_TASK_OUTPUT = 'BACKGROUND_TASK_OUTPUT';
export const TASK_STATUSES = ['PENDING', 'RUNNING', 'FAILED', 'SUCCESS', 'TIMEOUT', 'CANCELLED', 'LOST'] as const;
export type BackgroundTaskStatus = typeof TASK_STATUSES[number];
export interface BackgroundTask {
  id: string;
  sessionId: string;
  turnId: string;
  command: string;
  intention?: string | null;
  status: BackgroundTaskStatus;
  output?: string | null;
  exitCode?: number | null;
  truncated: boolean;
  createAt: string;
  completeAt?: string | null;
}
export interface BackgroundTaskChanged {
  rootSessionId: string;
  sessionId: string;
  taskId: string;
  status: BackgroundTaskStatus;
}
/**
 * 一段输出增量。
 *
 * <p>{@code offset} 是 {@code chunk} 首字符在整条输出中的下标。后端把 {@code long} 全局序列化成字符串
 * （雪花 ID 精度），这里一并归一成数字再交给视图：偏移只是字符计数，不会超过 2^53。</p>
 */
export interface BackgroundTaskOutput {
  rootSessionId: string;
  sessionId: string;
  taskId: string;
  offset: number;
  chunk: string;
}
const isId = (value: unknown): value is string => typeof value === 'string' && /^[1-9]\d*$/.test(value);
const toCount = (value: unknown): number | null => {
  if (typeof value === 'number') return Number.isSafeInteger(value) && value >= 0 ? value : null;
  if (typeof value === 'string' && /^\d+$/.test(value)) return Number(value);
  return null;
};
export function isBackgroundTaskChanged(value: unknown): value is BackgroundTaskChanged {
  if (!value || typeof value !== 'object') return false;
  const event = value as Record<string, unknown>;
  return isId(event.rootSessionId) && isId(event.sessionId) && isId(event.taskId)
    && TASK_STATUSES.includes(event.status as BackgroundTaskStatus);
}
/**
 * 校验并归一一条输出增量。
 *
 * @return 归一后的增量（{@code offset} 已是数字），形状不合法时返回 {@code null}
 */
export function readBackgroundTaskOutput(value: unknown): BackgroundTaskOutput | null {
  if (!value || typeof value !== 'object') return null;
  const event = value as Record<string, unknown>;
  const offset = toCount(event.offset);
  if (!isId(event.rootSessionId) || !isId(event.sessionId) || !isId(event.taskId)) return null;
  if (typeof event.chunk !== 'string' || event.chunk.length === 0 || offset === null) return null;
  return {
    rootSessionId: event.rootSessionId,
    sessionId: event.sessionId,
    taskId: event.taskId,
    offset,
    chunk: event.chunk,
  };
}
export function isBackgroundTask(value: unknown): value is BackgroundTask {
  if (!value || typeof value !== 'object') return false;
  const task = value as Record<string, unknown>;
  return isId(task.id) && isId(task.sessionId) && isId(task.turnId) && typeof task.command === 'string'
    && typeof task.createAt === 'string' && TASK_STATUSES.includes(task.status as BackgroundTaskStatus)
    && (task.intention == null || typeof task.intention === 'string')
    && (task.output == null || typeof task.output === 'string') && typeof task.truncated === 'boolean'
    && (task.exitCode == null || (typeof task.exitCode === 'number' && Number.isInteger(task.exitCode)))
    && (task.completeAt == null || typeof task.completeAt === 'string');
}
export const isTaskActive = (task: BackgroundTask): boolean => task.status === 'PENDING' || task.status === 'RUNNING';

/**
 * 格式化已完成后台任务的耗费时间。
 *
 * <p>仅针对 {@code SUCCESS} 且具备有效 {@code createAt}/{@code completeAt} 的任务计算；
 * 其余状态或时间缺失时返回 {@code null}，避免展示误导性的 0 秒。</p>
 *
 * @param task 包含状态与起止时间的任务摘要
 * @returns 耗时文案（如 {@code <1s}、{@code 12s}、{@code 1m 5s}、{@code 1h 2m}），不可计算时返回 {@code null}
 */
export function formatCompletedTaskDuration(
  task: Pick<BackgroundTask, 'status' | 'createAt' | 'completeAt'>,
): string | null {
  if (task.status !== 'SUCCESS' || !task.completeAt) return null;
  const started = Date.parse(task.createAt);
  const completed = Date.parse(task.completeAt);
  if (!Number.isFinite(started) || !Number.isFinite(completed)) return null;
  const ms = Math.max(0, completed - started);
  if (ms < 1000) return '<1s';
  const totalSeconds = Math.floor(ms / 1000);
  if (totalSeconds < 60) return `${totalSeconds}s`;
  if (totalSeconds < 3600) {
    const mins = Math.floor(totalSeconds / 60);
    const secs = totalSeconds % 60;
    return secs === 0 ? `${mins}m` : `${mins}m ${secs}s`;
  }
  const hours = Math.floor(totalSeconds / 3600);
  const mins = Math.floor((totalSeconds % 3600) / 60);
  return mins === 0 ? `${hours}h` : `${hours}h ${mins}m`;
}
