package com.summit.dp.team.infrastructure.persistence.po;

import lombok.Builder;
import lombok.Getter;
import lombok.extern.jackson.Jacksonized;

import java.time.Instant;

/**
 * Team 的 JSON 记录类型（{@code teams.json} 里的单条记录；库内的 {@code team} 表已由 V44 退休）。
 *
 * <p>{@code agentIds} 存逗号分隔字符串：成员只是一组 id，没有独立查询需求。</p>
 */
@Builder(toBuilder = true)
@Jacksonized
@Getter
public class TeamPO {
    private Long id;
    private String name;
    private Long commanderAgentId;
    private String agentIds;
    private Integer status;
    private String description;
    private String avatar;
    private Instant createTime;
    private Instant updateTime;
}
