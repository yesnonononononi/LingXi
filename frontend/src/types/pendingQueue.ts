/**
 * 待发送队列变化的实时通知（后端 {@code PENDING_QUEUE_CHANGED}）。
 *
 * <p>载荷只有会话 id：快照的权威在数据库，事件只负责说「该回查了」。
 * 拿事件里的字段去拼界面状态，等于在客户端造第二份真相。</p>
 */
export const PENDING_QUEUE_CHANGED = 'PENDING_QUEUE_CHANGED';

export interface PendingQueueChanged {
  sessionId: string;
}

const isId = (value: unknown): value is string => typeof value === 'string' && /^[1-9]\d*$/.test(value);

export function isPendingQueueChanged(value: unknown): value is PendingQueueChanged {
  if (!value || typeof value !== 'object') return false;
  return isId((value as Record<string, unknown>).sessionId);
}
