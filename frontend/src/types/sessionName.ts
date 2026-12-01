/**
 * 会话名被系统自动更新（后端 {@code SESSION_RENAMED}）。
 *
 * <p>模型命名发生在首条消息受理之后：受理那一刻前端已经重拉过一次列表，拿到的是后端写下的
 * 截断名。这条事件说明有了更好的名字，宿主按 id 改本地那一条即可，不必再拉整份列表。</p>
 */
export const SESSION_RENAMED = 'SESSION_RENAMED';

export interface SessionRenamed {
  sessionId: string;
  name: string;
}

const isId = (value: unknown): value is string => typeof value === 'string' && /^[1-9]\d*$/.test(value);

export function isSessionRenamed(value: unknown): value is SessionRenamed {
  if (!value || typeof value !== 'object') return false;
  const record = value as Record<string, unknown>;
  return isId(record.sessionId) && typeof record.name === 'string' && record.name.length > 0;
}
