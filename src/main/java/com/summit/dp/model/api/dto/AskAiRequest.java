package com.summit.dp.model.api.dto;

import com.summit.dp.model.application.vo.AskAiQuery;

/**
 * 「问 AI」的 HTTP 契约。模型由后端按设置里的旁路模型决定，请求不接受调用方指定。
 *
 * @param selection      选中的文本
 * @param sourceKind     选区来源类别（message / code / input）
 * @param sourceRole     来源消息角色（user / assistant）
 * @param sessionTitle   来源会话标题
 * @param nearbyText     选区前后的邻近文本
 * @param fileName       来源文件名（带扩展名，不含目录）
 * @param conversationId 续聊的对话标识；空表示新开一段对话
 * @param question       本轮追问；首轮可空
 */
public record AskAiRequest(
        String selection,
        String sourceKind,
        String sourceRole,
        String sessionTitle,
        String nearbyText,
        String fileName,
        String conversationId,
        String question
) {
    /**
     * 转成应用层入参。
     *
     * @return 不修改任何字段的问询对象
     */
    public AskAiQuery toQuery() {
        return new AskAiQuery(selection, sourceKind, sourceRole, sessionTitle, nearbyText, fileName,
                conversationId, question);
    }
}
