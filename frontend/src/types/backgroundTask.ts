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
