package com.summit.lx.team.application.command;

import lombok.Data;

/** 团队成员关联记录入参：成员身份 + 责任分工 */
@Data
public class TeamAgentCommand {
    private Long agentId;
    /** 责任分工，可空 */
    private String responsibility;
}
