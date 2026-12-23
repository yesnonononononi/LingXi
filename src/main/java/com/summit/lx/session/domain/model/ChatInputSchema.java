package com.summit.lx.session.domain.model;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

/**
 * 用户消息的结构化输入 Schema：随消息一起落库、下发与重发的语义数据。
 *
 * <p>只存业务事实与稳定的图片引用，不存像素尺寸、文案模板或展示样式 —— 喂给模型的措辞可以
 * 任意演进，历史消息的渲染不受影响。多态判别键是 JSON 的 {@code type} 字段。</p>
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
        @JsonSubTypes.Type(value = CodeReviewSchema.class, name = "code_review"),
        @JsonSubTypes.Type(value = ImageReviewSchema.class, name = "image_review"),
        @JsonSubTypes.Type(value = SkillSchema.class, name = "skill")
})
public sealed interface ChatInputSchema permits CodeReviewSchema, ImageReviewSchema, SkillSchema {

    /** Schema 类型标识，同时是 JSON 的多态判别键。 */
    String type();
}
