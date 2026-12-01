package com.summit.dp.model.application.vo;

/**
 * 「问 AI」一次问询的全部入参。
 *
 * <p>字段多且互相独立，用记录类收敛，避免服务方法开一长串同级参数。</p>
 *
 * @param selection    用户选中的文本，必填，也是唯一被解释的对象
 * @param sourceKind   选区来源类别：{@code message} / {@code code} / {@code input}；空表示来源不明
 * @param sourceRole   来源消息的角色：{@code user} / {@code assistant}；仅 {@code message} 时有意义
 * @param sessionTitle 来源会话标题，仅用于让解释贴合话题
 * @param nearbyText   选区前后的邻近文本，帮助消除指代
 * @param modelId      指定模型；{@code null} 表示沿用设置里选中的模型
 */
public record AskAiQuery(
        String selection,
        String sourceKind,
        String sourceRole,
        String sessionTitle,
        String nearbyText,
        Long modelId
) {
}
