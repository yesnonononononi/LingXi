package com.summit.lx.model.application.vo;

/**
 * 「问 AI」一次问询的全部入参。
 *
 * <p>字段多且互相独立，用记录类收敛，避免服务方法开一长串同级参数。
 * 模型不由调用方指定：统一走设置里的旁路模型。</p>
 *
 * @param selection    用户选中的文本，必填，也是唯一被解释的对象
 * @param sourceKind   选区来源类别：{@code message} / {@code code} / {@code input}；空表示来源不明
 * @param sourceRole   来源消息的角色：{@code user} / {@code assistant}；仅 {@code message} 时有意义
 * @param sessionTitle 来源会话标题，仅用于让解释贴合话题
 * @param nearbyText   选区前后的邻近文本，帮助消除指代
 * @param fileName     来源文件名（带扩展名，不含目录）；仅代码来源有意义
 * @param conversationId 续聊的对话标识；空表示这是新对话
 * @param question     本轮追问；首轮可空（按「解释这段文本」处理）
 * @param sessionId    来源会话标识（可选）；仅用于渲染旁路模型的动态请求头，缺省时回落到 {@code conversationId}
 * @param locale       用户界面语言代码（{@code zh-CN} / {@code en-US}）；空表示未知，按原文语言解释
 */
public record AskAiQuery(
        String selection,
        String sourceKind,
        String sourceRole,
        String sessionTitle,
        String nearbyText,
        String fileName,
        String conversationId,
        String question,
        String sessionId,
        String locale
) {
    /** 兼容不带来源会话标识与界面语言的调用（动态请求头回落到 {@code conversationId}，语言回落到原文语言）。 */
    public AskAiQuery(
            String selection,
            String sourceKind,
            String sourceRole,
            String sessionTitle,
            String nearbyText,
            String fileName,
            String conversationId,
            String question
    ) {
        this(selection, sourceKind, sourceRole, sessionTitle, nearbyText, fileName, conversationId, question, null, null);
    }
}
