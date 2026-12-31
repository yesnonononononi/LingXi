import type {ChatSession} from '../types/chat';

export type SessionIndicator = 'WAITING' | 'COMPLETED' | 'FAILED' | 'RUNNING' | 'SIDE_RUNNING';

export function resolveSessionIndicator(
  session: Pick<ChatSession, 'isRead' | 'renderStatus' | 'subSessions' | 'hasRunningSideChat'>,
  active = false,
): SessionIndicator | null {
  // 根会话选中或已读，也不能掩盖仍在运行的子会话。
  if (session.subSessions?.some(sub => sub.renderStatus === 'RUNNING')) return 'RUNNING';
  // 后台进行态（运行中 / 已暂停待确认）始终显示，不受已读状态遮盖；优先于旁路运行态。
  if (!active && (session.renderStatus === 'RUNNING' || session.renderStatus === 'WAITING')) {
    return session.renderStatus;
  }
  // 存在正在运行的依附侧栏会话（挂在自身或子会话下）：选中或已读均不隐藏，与主运行态作差异化展示。
  if (session.hasRunningSideChat || session.subSessions?.some(sub => sub.hasRunningSideChat)) {
    return 'SIDE_RUNNING';
  }
  if (active) return null;

  if (session.isRead !== false) return null;
  return session.renderStatus ?? null;
}
