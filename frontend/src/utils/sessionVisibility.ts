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
 * 子会话按业务来源分组：团队委派 vs 工作流节点。
 *
 * <p>各界面入口一律按此白名单分流消费，不再在多处散落写反向过滤条件。</p>
 */
export interface SubSessionPartition<T extends { source?: string | null }> {
  teamSubSessions: T[];
  workflowNodeSessions: T[];
}

/**
 * 将子会话列表按来源拆分为「团队委派」与「工作流节点」两路。
 */
export const partitionSubSessions = <T extends { source?: string | null }>(
  sessions: readonly T[] | null | undefined,
): SubSessionPartition<T> => {
  const teamSubSessions: T[] = [];
  const workflowNodeSessions: T[] = [];
  for (const session of sessions ?? []) {
    if (isWorkflowNodeSubSession(session)) {
      workflowNodeSessions.push(session);
    } else {
      teamSubSessions.push(session);
    }
  }
  return { teamSubSessions, workflowNodeSessions };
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

/**
 * 从子会话集合中收敛掉工作流节点子会话，只保留团队委派产生的子代理成员。
 */
export const filterTeamSubSessions = <T extends { source?: string | null }>(
  sessions: readonly T[] | null | undefined,
): T[] => partitionSubSessions(sessions).teamSubSessions;
