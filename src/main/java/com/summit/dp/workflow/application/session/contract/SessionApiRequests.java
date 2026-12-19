package com.summit.dp.workflow.application.session.contract;

import java.util.List;

/**
 * 统一 {@code /sessions} 控制面请求与回执集合。
 */
public final class SessionApiRequests {

    private SessionApiRequests() {
    }

    /** 创建会话请求。 */
    public record CreateSessionRequest(
            String cwd,
            String name,
            String mode,
            String modelId,
            String permissionMode,
            String teamId,
            String executorAgentId
    ) {
    }

    /** 分叉会话请求。 */
    public record ForkSessionRequest(String fromTurnId) {
    }

    /** 会话配置补丁请求：null 表示保持不变，空串表示清空为继承全局默认。 */
    public record ConfigPatchRequest(
            String mode,
            String modelId,
            String permissionMode
    ) {
    }

    /** 发起对话轮次请求。 */
    public record PromptRequest(
            List<ContentBlock> prompt,
            String commandId,
            String mode
    ) {
    }

    /** 对话轮次受理回执。 */
    public record PromptAcceptedResponse(
            String sessionId,
            String turnId,
            boolean accepted,
            String state
    ) {
    }

    /** 人工交互决策请求（权限审批或结构化提问）。 */
    public record InteractionResponseRequest(
            String commandId,
            String action,
            Long expectedVersion,
            String text
    ) {
    }
}
