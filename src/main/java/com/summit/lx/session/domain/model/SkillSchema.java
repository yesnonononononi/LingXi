package com.summit.lx.session.domain.model;

import com.summit.lx.shared.exception.ClientException;

import java.util.List;

/**
 * 技能 Schema：用户在本轮显式选定的技能，只保存技能名这一条业务事实。
 *
 * <p>正文既不入库也不下发：它由 {@code SkillFormatterStrategy} 在组装模型输入时按当前技能目录
 * 解析（技能是文件，正文改了下一次发送就生效），历史消息只留「当时选了哪个技能」。</p>
 *
 * @param name 技能名（元信息里的 name；同名由靠前的技能根胜出）
 */
public record SkillSchema(String name) implements ChatInputSchema {

    /**
     * 内置浏览器操控技能名。
     *
     * <p>它强依赖本地 lingxi-browser MCP 与交互工具，外部 ACP 进程一侧没有这些能力，
     * 因此「本轮选没选内置浏览器技能」必须由唯一判据给出，调用方不再各写一遍技能名比对。</p>
     */
    public static final String BROWSER_CONTROL = "browser-control";

    public SkillSchema {
        name = name == null ? "" : name.trim();
        if (name.isEmpty()) {
            throw new ClientException("技能名称不能为空");
        }
    }

    @Override
    public String type() {
        return "skill";
    }

    /** 本轮选定的技能里是否含内置浏览器操控技能（含 `/browser` 快捷指令自动注入）。 */
    public static boolean containsBrowserControl(List<ChatInputSchema> schemas) {
        for (ChatInputSchema schema : schemas) {
            if (schema instanceof SkillSchema skill && BROWSER_CONTROL.equals(skill.name())) {
                return true;
            }
        }
        return false;
    }
}
