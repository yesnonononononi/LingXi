package com.summit.dp.tools.application.vo;

import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 工具配置分组：智能体与团队配工具时按它分段展示，避免几十个工具挤成一个平面列表。
 *
 * <p>{@code code} 既是判别码也是唯一线上值，前端拿它查组名文案与组序；
 * <b>改中文名不动机器码</b>，与工具展示名（{@code toolDisplayNames}）是两条独立出口。</p>
 *
 * <p>枚举声明顺序即界面组序，无需前端再排一次；{@link #OTHER} 永远排在最后。</p>
 */
public enum ToolCategory {

    /** 工作区文件读写、检索与删除 */
    FILE_SYSTEM("file-system"),

    /** 图片读取与生成：与文本读写分属两类，混在一起用户找不到 */
    IMAGE("image"),

    /** 终端命令与后台任务管理 */
    COMMAND("command"),

    /** 三层记忆与项目 wiki */
    MEMORY_WIKI("memory-wiki"),

    /** 执行清单：多步任务的可维护待办 */
    CHECKLIST("checklist"),

    /** 计划书与人工选择：都是给用户出卡片 */
    PLAN("plan"),

    /** 子代理协作面：委派、查看、终止、Agent 间邮件 */
    COLLABORATION("collaboration"),

    /** MCP 与渐进披露的工具检索 */
    MCP("mcp"),

    /** Skill 正文读取 */
    SKILL("skill"),

    /** 定时任务 */
    SCHEDULE("schedule"),

    /** 上下文压缩 */
    CONTEXT("context"),

    /** 兜底：MCP 动态下发或新增但未登记类别的工具，排在最后，绝不隐藏工具 */
    OTHER("other");

    private final String code;

    ToolCategory(String code) {
        this.code = code;
    }

    /** 线上判别码：Jackson 直接按它序列化，前端拿到的是小写连字符码而不是枚举常量名。 */
    @JsonValue
    public String code() {
        return code;
    }
}
