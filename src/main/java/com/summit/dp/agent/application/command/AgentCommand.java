package com.summit.dp.agent.application.command;

import lombok.Data;

import java.util.List;

/** Agent 应用层命令 */
@Data
public class AgentCommand {
    private Long id;
    private String name;
    private Long modelId;
    private List<String> toolList;
    private String prompt;
    private String description;
    /** 头像（Emoji 或图片 URL），可空 */
    private String avatar;
    /** 是否可作为子代理被委派；null 表示不修改（更新时）或取默认 false（新建时） */
    private Boolean delegatable;
}
