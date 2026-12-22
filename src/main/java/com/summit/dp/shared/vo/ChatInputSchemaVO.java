package com.summit.dp.shared.vo;

import com.summit.dp.session.domain.model.ChatInputSchema;
import com.summit.dp.session.domain.model.CodeReviewSchema;
import com.summit.dp.session.domain.model.ImageReviewSchema;
import com.summit.dp.session.domain.model.SkillSchema;

import java.util.List;

/**
 * 用户消息结构化输入 Schema 的对外视图：前端按 {@link #type()} 分派渲染。
 *
 * <p><b>纯内存转换</b>：只做字段搬运与 URL 拼接，不触达任何仓储或存储。</p>
 *
 * <p>同一条消息的 Schema 列表为空时，前端降级走纯文本反解（旧数据与普通文本消息都是这种形态）。</p>
 */
public sealed interface ChatInputSchemaVO permits CodeReviewSchemaVO, ImageReviewSchemaVO, SkillSchemaVO {

    /** Schema 类型标识：{@code code_review} / {@code image_review} / {@code skill}。 */
    String type();

    /**
     * 把落库的 Schema 列表转为下发视图。
     *
     * @param schemas   归档态 Schema（{@code null} 或空表示普通文本消息）
     * @param sessionId 消息所属会话，用于拼附件读取 URL
     * @return 下发视图列表；无 Schema 时为空列表
     */
    static List<ChatInputSchemaVO> fromList(List<ChatInputSchema> schemas, long sessionId) {
        if (schemas == null || schemas.isEmpty()) {
            return List.of();
        }
        return schemas.stream().map(schema -> from(schema, sessionId)).toList();
    }

    /**
     * 单条 Schema 转换：封闭类型穷举分派，新增 Schema 类型时编译器会要求在这里补一支。
     *
     * @param schema    归档态 Schema
     * @param sessionId 消息所属会话
     * @return 下发视图
     */
    static ChatInputSchemaVO from(ChatInputSchema schema, long sessionId) {
        return switch (schema) {
            case CodeReviewSchema review -> CodeReviewSchemaVO.from(review);
            case ImageReviewSchema review -> ImageReviewSchemaVO.from(review, sessionId);
            case SkillSchema skill -> SkillSchemaVO.from(skill);
        };
    }
}
