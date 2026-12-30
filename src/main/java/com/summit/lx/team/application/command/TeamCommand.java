package com.summit.lx.team.application.command;

import lombok.Data;

import java.util.List;

/** Team 应用层命令 */
@Data
public class TeamCommand {
    private Long id;
    private String name;
    private String description;
    /** 团队规则：全员提示词注入列，可空 */
    private String rules;
    /** 头像（Emoji 或图片 URL），可空 */
    private String avatar;
    private Long commanderAgentId;
    /** 成员关联记录（成员身份 + 责任分工） */
    private List<TeamAgentCommand> teamAgents;
}
