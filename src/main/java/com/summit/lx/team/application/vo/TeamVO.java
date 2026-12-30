package com.summit.lx.team.application.vo;

import com.summit.lx.agent.application.vo.AgentVO;
import lombok.Builder;
import lombok.Getter;

import java.util.List;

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
    private List<AgentVO> agents;
}
