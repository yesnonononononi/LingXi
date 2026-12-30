package com.summit.lx.team.application.vo;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.summit.lx.agent.application.vo.AgentVO;
import lombok.Builder;
import lombok.Getter;

import java.util.List;
import java.util.Objects;

/** Team 视图对象 */
@Builder
@Getter
public class TeamVO {
    private Long id;
    private String name;
    private String commanderName;
    private Long commanderAgentId;
    private String description;
    /** 团队规则：全员提示词注入列 */
    private String rules;
    /** 头像（Emoji 或图片 URL），可空 */
    private String avatar;
    /** 成员关联记录（含指挥者），顺序即团队成员顺序；Agent 已被删除的记录在读取侧剔除 */
    private List<TeamAgentVO> teamAgents;

    /**
     * 已解析的成员 Agent 列表，顺序同 {@link #teamAgents}。
     *
     * <p>执行侧（提示词名单、委派目标校验）只认它；{@code @JsonIgnore} 保证接口报文里
     * 不会把同一份 Agent 再传一遍。</p>
     */
    @JsonIgnore
    public List<AgentVO> getAgents() {
        if (teamAgents == null) {
            return List.of();
        }
        return teamAgents.stream()
                .filter(Objects::nonNull)
                .map(TeamAgentVO::getAgent)
                .filter(Objects::nonNull)
                .toList();
    }
}
