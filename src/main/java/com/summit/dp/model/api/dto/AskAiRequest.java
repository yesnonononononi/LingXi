package com.summit.dp.model.api.dto;

import com.summit.dp.model.application.vo.AskAiQuery;

/**
 * 「问 AI」的 HTTP 契约。
 *
 * @param selection    选中的文本
 * @param sourceKind   选区来源类别（message / code / input）
 * @param sourceRole   来源消息角色（user / assistant）
 * @param sessionTitle 来源会话标题
 * @param nearbyText   选区前后的邻近文本
 * @param modelId      指定模型，可空
 */
public record AskAiRequest(
        String selection,
        String sourceKind,
        String sourceRole,
        String sessionTitle,
        String nearbyText,
        Long modelId
) {
    /**
     * 转成应用层入参。
     *
     * @return 不修改任何字段的问询对象
     */
    public AskAiQuery toQuery() {
        return new AskAiQuery(selection, sourceKind, sourceRole, sessionTitle, nearbyText, modelId);
    }
}
