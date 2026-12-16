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
 * <p>排除四类：草稿会话（还没发过首条消息的暂存位）、定时任务审计会话（{@code SCHEDULED}）、
 * 侧栏聊天会话（{@code SIDE}）、工作流节点子会话（{@code WORKFLOW_NODE}）。
 * 后端 {@code SessionMapper.HIDDEN_SOURCES} 是同口径的另一半，改这里必须同步那边，
 * 否则「后端分页少一行 / 前端多一行」会同时出现。</p>
 *
 * <p>侧栏聊天会话虽然也是正式会话（重启不丢），但它依附于某个来源会话，
 * 只能通过该来源会话的入口找回，混进主列表等于把「旁路对话」当成「又一个会话」。</p>
 */
export const isMainListSession = (session: SessionVisibilityFacts): boolean => {
  if (session.isDraft === true) return false;
  return session.source !== 'SCHEDULED'
    && session.source !== 'SIDE'
    && session.source !== 'WORKFLOW_NODE';
};

/**
 * 是否为工作流节点子会话：依附主会话会话树以便复用实时流与级联清理，
 * 但在侧栏分支、团队协作胶囊、子会话概览等普通子代理列表里需要收敛隐藏。
 */
export const isWorkflowNodeSubSession = (
  session: { source?: string | null } | null | undefined,
): boolean => session?.source === 'WORKFLOW_NODE';

/**
 * 从子会话集合中收敛掉工作流节点子会话，只保留团队委派产生的子代理成员。
 */
export const filterTeamSubSessions = <T extends { source?: string | null }>(
  sessions: readonly T[] | null | undefined,
): T[] => (sessions ?? []).filter(session => !isWorkflowNodeSubSession(session));
