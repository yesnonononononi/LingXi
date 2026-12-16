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
 * 侧栏聊天会话（{@code SIDE}）。后端 {@code SessionMapper.HIDDEN_SOURCES} 是同口径的另一半，
 * 改这里必须同步那边，否则「后端分页少一行 / 前端多一行」会同时出现。</p>
 *
 * <p>{@code WORKFLOW} 主会话需要留在工作区的「工作流」二级文件夹中（不隐藏）；
 * 工作流节点子会话则归在子会话列表里，用 {@link isWorkflowNodeSubSession} 与普通委派子代理隔离。</p>
 */
export const isMainListSession = (session: SessionVisibilityFacts): boolean => {
  if (session.isDraft === true) return false;
  return session.source !== 'SCHEDULED' && session.source !== 'SIDE';
};

/**
 * 是否为工作流节点子会话：在子会话列表语境下 {@code source === 'WORKFLOW'} 即代表工作流节点，
 * 依附主会话会话树以复用实时流与级联清理，但在侧栏分支、底部团队胶囊、子会话概览里收敛隐藏。
 */
export const isWorkflowNodeSubSession = (
  session: { source?: string | null } | null | undefined,
): boolean => session?.source === 'WORKFLOW';

/**
 * 从子会话集合中收敛掉工作流节点子会话，只保留团队委派产生的子代理成员。
 */
export const filterTeamSubSessions = <T extends { source?: string | null }>(
  sessions: readonly T[] | null | undefined,
): T[] => (sessions ?? []).filter(session => !isWorkflowNodeSubSession(session));
