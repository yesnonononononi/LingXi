package com.summit.lx.team.application.vo;

import com.summit.lx.agent.application.vo.AgentVO;
import lombok.Builder;
import lombok.Getter;

/** 团队成员关联记录视图：成员身份 + 责任分工 + 已解析的 Agent 本体 */
@Builder
@Getter
public class TeamAgentVO {
    private Long agentId;
    /** 责任分工，可空 */
    private String responsibility;
    /** 成员 Agent 本体（团队读取侧已剔除 Agent 不存在的记录） */
    private AgentVO agent;

    /** 便捷构造：按 Agent 生成一条无责任的关联记录（无责任分工的装配与用例）。 */
    public static TeamAgentVO of(AgentVO agent) {
        return TeamAgentVO.builder()
                .agentId(agent == null ? null : agent.getId())
                .agent(agent)
                .build();
    }
}
