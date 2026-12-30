package com.summit.lx.agent.application.port;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 团队归属查询（端口）：删除 Agent 前判断它是否还是某个团队的成员。
 *
 * <p><b>为什么是端口</b>：查询能力在团队模块，依赖方向是 team → agent（团队要校验成员 Agent），
 * agent 模块直接依赖团队模块就成了双向依赖。实现在 {@code com.summit.lx.team} 侧提供。</p>
 */
public interface TeamMembershipQuery {

    /**
     * @param agentIds 待查的 Agent 标识
     * @return agentId → 以它为成员的团队名（同一 Agent 可在多个团队里）；无引用的不在结果里
     */
    Map<Long, List<String>> teamNamesByAgentIds(Collection<Long> agentIds);
}
