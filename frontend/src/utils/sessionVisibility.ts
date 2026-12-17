import type {ChatSession} from '../types/chat';

/**
 * 主会话列表的可见性事实集。
 *
 * <p>只取判据真正用到的两个字段，因此侧栏分组（{@link ChatSession}）与
 * 应用状态灌入（{@code SessionVO}）两条不同的数据来源都能直接复用同一份判据 ——
 * 判据若各写一份，早晚会一边过滤掉侧栏、另一边照旧灌进来。</p>
 */
export interface SessionVisibilityFacts {
  isDraft?: boolean;
  source?: ChatSession['source'];
}

/**
 * 是否属于主会话列表（唯一判据）。
 *
 * <p>排除三类：草稿会话（还没发过首条消息的暂存位）、定时任务审计会话（{@code SCHEDULED}）、
 * 侧栏聊天会话（{@code SIDE}）。后端 {@code SessionMapper.HIDDEN_SOURCES}
 * 是同口径的另一半，改这里必须同步那边，否则「后端分页少一行 / 前端多一行」会同时出现。</p>
 */
export const isMainListSession = (session: SessionVisibilityFacts): boolean => {
  if (session.isDraft === true) return false;
  return session.source !== 'SCHEDULED' && session.source !== 'SIDE';
};

/**
 * 从子会话集合中按 id 精确查找对应 VO（字符串口径比较，兼容雪花 id）。
 */
export const findChildSessionById = <T extends { id?: string | number | null }>(
  sessions: readonly T[] | null | undefined,
  subSessionId: string | number | null | undefined,
): T | null => {
  if (subSessionId == null || !sessions?.length) return null;
  const target = String(subSessionId);
  return sessions.find(sub => sub?.id != null && String(sub.id) === target) ?? null;
};

