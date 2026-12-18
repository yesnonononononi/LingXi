package com.summit.dp.workflow.api.request;

import java.util.List;

/**
 * 聊天请求入参。
 *
 * <p>{@code teamId} 已移除：会话绑定的团队是会话自身的属性，聊天请求不带团队维度的选择
 * —— 否则调用方可以在后续轮次把会话改绑到另一个团队。团队换绑走
 * {@code POST /session/{id}/team}（前端团队下拉框的同步落点）。</p>
 *
 * <p><b>图片地址不在这里</b>：表单的 {@code imageUrl} 由控制器按原始参数值读取
 * （见 {@code ChatController#imageAddresses}），绕开「字符串转集合按逗号切」的绑定语义，
 * 否则单张 Data URL 会被切成两段。</p>
 *
 * <p>{@code draftImageIds} 是草稿目录里的图片标识：图片字节由上传接口先落盘，
 * 这里只传可重复的标识，不在发送请求里再搬一次字节。</p>
 *
 * <p>{@code inputSchemas} 是结构化输入 Schema 的 JSON 数组字符串（代码行评论 / 图片截取评论）：
 * 多态 {@code List<ChatInputSchema>} 无法靠 {@code @ModelAttribute} 直接反序列化，因此以原文字符串
 * 收进来，由控制器解析。空串与 {@code null} 都表示本次不带 Schema。</p>
 */
public record ChatRequest(
        String input,
        Long sessionId,
        String workDir,
        Long modelId,
        Long messageId,
        Long workspaceId,
        /* 直接指定单个 Agent 聊天时的 Agent ID；团队模式无需传（由编排器取指挥者）。 */
        Long agentId,
        /* 本次发送意图：AUTO / PLAN / ASK，决定只读收口与工具裁剪；空白按 AUTO。 */
        String mode,
        /* 本次消息引用的草稿图片标识（可重复的 draftImageIds 表单字段）。 */
        List<String> draftImageIds,
        /* 本次消息引用的会话文档/文本附件标识（可重复的 attachmentIds 表单字段）。 */
        List<String> attachmentIds,
        /* 本次消息的结构化输入 Schema（JSON 数组字符串）：空串或 null 表示不带。 */
        String inputSchemas,
        /* 本次发送的幂等键：前端重试必须复用同一个，受理按它判重。 */
        String commandId
) {
}
