package com.summit.lx.workflow.api.request;

import java.util.List;

/**
 * 聊天请求入参。
 *
 * <p>{@code teamId} 与 {@code agentId} 都不在这里：执行绑定（协作团队 / 单 Agent 执行体 / 权限档位）
 * 是会话自身的属性，只经 {@code PUT /session/{id}/execution-binding} 变更，聊天请求既不带也不回写
 * —— 否则调用方可以在后续轮次把会话改绑到另一个团队或执行体。</p>
 *
 * <p><b>图片地址不在这里</b>：表单的 {@code imageUrl} 由控制器按原始参数值读取
 * （见 {@code ChatController#imageAddresses}），绕开「字符串转集合按逗号切」的绑定语义，
 * 否则单张 Data URL 会被切成两段。</p>
 *
 * <p>{@code draftImageIds} 是草稿目录里的图片标识：图片字节由上传接口先落盘，
 * 这里只传可重复的标识，不在发送请求里再搬一次字节。</p>
 *
 * <p><b>不带 {@code modelId}</b>：本轮用哪个模型只由服务端记录决定（所绑定 Agent 的模型或显式
 * 「跟随默认模型」，否则取 {@code user_configs.model_id}）。前端输入栏的模型选择器只负责展示
 * 与改配置（{@code /config/current/update}），不参与本轮选型 —— 它一旦回落列表首项，
 * 采信它就会跑在一个用户并没有选过的模型上。</p>
 *
 * <p>{@code inputSchemas} 是结构化输入 Schema 的 JSON 数组字符串（代码行评论 / 图片截取评论）：
 * 多态 {@code List<ChatInputSchema>} 无法靠 {@code @ModelAttribute} 直接反序列化，因此以原文字符串
 * 收进来，由控制器解析。空串与 {@code null} 都表示本次不带 Schema。</p>
 *
 * <p>{@code worktreeBranch} / {@code worktreeCreateBranch} 是首条命令的可选工作树创建意图：
 * 分支名为空即表示不带意图。是否允许建树由服务端判定 —— 它只对待发草稿会话成立，
 * 请求声明意图不等于获准。</p>
 */
public record ChatRequest(
        String input,
        Long sessionId,
        Long messageId,
        String cwd,
        /* 本轮是否为 {@code /plan} 快捷命令：只影响本轮（只读 + 允许 create_plan），不落库。
         * 必须是包装类型：表单里不带该字段时绑定结果为 null，原始类型会把「没传」判成转换失败。 */
        Boolean plan,
        /* 本次消息引用的草稿图片标识（可重复的 draftImageIds 表单字段）。 */
        List<String> draftImageIds,
        /* 本次消息引用的会话文档/文本附件标识（可重复的 attachmentIds 表单字段）。 */
        List<String> attachmentIds,
        /* 本次消息的结构化输入 Schema（JSON 数组字符串）：空串或 null 表示不带。 */
        String inputSchemas,
        /* 本次发送的幂等键：前端重试必须复用同一个，受理按它判重。 */
        String commandId,
        /* 首条命令的工作树分支名；空表示本轮不在新工作树中启动。 */
        String worktreeBranch,
        /* 是否新建工作树分支；缺省视为「复用已有分支」。 */
        Boolean worktreeCreateBranch
) {
}
