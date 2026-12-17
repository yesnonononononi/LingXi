package com.summit.dp.agent.application.command;

import lombok.Data;

import java.util.List;

/** Agent 应用层命令 */
@Data
public class AgentCommand {
    private Long id;
    private String name;
    /** 基座模型；{@code null}/{@code 0} 视为「跟随默认模型」，更新时 {@code null} 仍表示不修改。 */
    private Long modelId;
    private List<String> toolList;
    private String prompt;
    private String description;
    /** 头像（Emoji 或图片 URL），可空 */
    private String avatar;
    /** 是否可作为子代理被委派；null 表示不修改（更新时）或取默认 false（新建时） */
    private Boolean delegatable;
    /** 思考强度（off/low/medium/high/xhigh/max）：null 不修改，空串=沿用全局设置 */
    private String reasoningEffort;
}
