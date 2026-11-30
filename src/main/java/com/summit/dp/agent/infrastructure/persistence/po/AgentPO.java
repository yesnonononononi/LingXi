package com.summit.dp.agent.infrastructure.persistence.po;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * Agent 的 JSON 记录类型（{@code agents.json} 里的单条记录；库内的 {@code agent} 表已由 V44 退休）。
 *
 * <p>{@code prompt} / {@code toolList} 在这里是普通字符串字段：JSON 存储不需要 CLOB 类型处理器，
 * 大文本随整条记录一起落文件。</p>
 */
@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
public class AgentPO {
    private Long id;
    private String name;
    private Long modelId;
    /** 工具清单 JSON 字符串，如 ["read_file","write_file"] */
    private String toolList;
    /** 系统提示词全文 */
    private String prompt;
    private String description;
    private String avatar;
    /** 是否可作为子代理被委派（通用子代理池的准入标记） */
    private Boolean delegatable;
    private Integer status;
    private Instant createTime;
    private Instant updateTime;
}
