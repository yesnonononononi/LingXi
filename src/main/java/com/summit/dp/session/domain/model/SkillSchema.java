package com.summit.dp.session.domain.model;

import com.summit.dp.shared.exception.ClientException;

/**
 * 技能 Schema：用户在本轮显式选定的技能，只保存技能名这一条业务事实。
 *
 * <p>正文既不入库也不下发：它由 {@code SkillFormatterStrategy} 在组装模型输入时按当前技能目录
 * 解析（技能是文件，正文改了下一次发送就生效），历史消息只留「当时选了哪个技能」。</p>
 *
 * @param name 技能名（元信息里的 name；同名由靠前的技能根胜出）
 */
public record SkillSchema(String name) implements ChatInputSchema {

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
}
