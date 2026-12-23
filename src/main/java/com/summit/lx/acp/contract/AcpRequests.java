package com.summit.lx.acp.contract;

import java.util.List;
import java.util.Map;

/**
 * ACP 统一控制面请求体集合。
 */
public final class AcpRequests {

    private AcpRequests() {
    }

    /** 创建会话请求。 */
    public record CreateSessionRequest(
            String cwd,
            String name,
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
            String modelId,
            String permissionMode
    ) {
    }

    /** 设置会话标题请求（对应 ACP {@code session/set_title}）。 */
    public record SetTitleRequest(String title) {
    }

    /**
     * 发起对话轮次请求。
     *
     * <p>{@code plan} 是本轮 {@code /plan} 开关：本轮以只读访问档位执行并允许出方案卡，
     * 不落库、不改会话状态。</p>
     */
    public record PromptRequest(
            List<ContentBlock> prompt,
            String commandId,
            Boolean plan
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

    /** 人工交互决策请求（权限审批、计划审批或结构化提问）。 */
    public record InteractionResponseRequest(
            String commandId,
            String action,
            Long expectedVersion,
            String text,
            Map<String, String> decisionAnswers
    ) {
        public InteractionResponseRequest(String commandId, String action, Long expectedVersion, String text) {
            this(commandId, action, expectedVersion, text, null);
        }
    }
}
