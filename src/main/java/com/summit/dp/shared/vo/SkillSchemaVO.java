package com.summit.dp.shared.vo;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.summit.dp.session.domain.model.SkillSchema;

/**
 * 技能选择的下发视图：只带技能名。
 *
 * <p>回放里气泡靠它显示「这一轮选了哪个技能」，技能正文不进视图 —— 那是模型输入，
 * 不是用户消息要展示的内容。</p>
 *
 * @param type 固定为 {@code skill}
 * @param name 技能名
 */
public record SkillSchemaVO(
        @JsonProperty("type") String type,
        @JsonProperty("name") String name
) implements ChatInputSchemaVO {

    /**
     * 按归档态 Schema 装配视图。
     *
     * @param schema 技能 Schema
     * @return 下发视图
     */
    public static SkillSchemaVO from(SkillSchema schema) {
        return new SkillSchemaVO(schema.type(), schema.name());
    }
}
