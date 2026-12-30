package com.summit.lx.team.infrastructure.persistence.po;

import lombok.Builder;
import lombok.Getter;
import lombok.extern.jackson.Jacksonized;

import java.time.Instant;
import java.util.List;

/**
 * Team 的 JSON 记录类型（{@code teams.json} 里的单条记录；库内的 {@code team} 表已由 V45 退休）。
 *
 * <p>成员落成 {@code teamAgents} 关联记录（成员 + 责任分工），不再用逗号分隔的 id 串 ——
 * 后者装不下成员自己的属性，改责任得再加一个平行数组。</p>
 */
@Builder(toBuilder = true)
@Jacksonized
@Getter
public class TeamPO {
    private Long id;
    private String name;
    private Long commanderAgentId;
    /** 成员关联记录（含指挥者） */
    private List<TeamAgentPO> teamAgents;
    private String description;
    /** 团队规则：全员提示词注入列（描述只作展示，不进提示词） */
    private String rules;
    private String avatar;
    private Instant createTime;
    private Instant updateTime;

    /** 成员关联记录：成员标识 + 责任分工 */
    @Builder(toBuilder = true)
    @Jacksonized
    @Getter
    public static class TeamAgentPO {
        private Long agentId;
        /** 责任分工，可空 */
        private String responsibility;
    }
}
