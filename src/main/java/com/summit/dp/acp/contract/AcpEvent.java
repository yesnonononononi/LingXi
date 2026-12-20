package com.summit.dp.acp.contract;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

import java.util.List;
import java.util.Map;

/**
 * ACP 统一流式事件契约。
 *
 * <p>A 类为 ACP 核心同构事件（{@code lx acp} 1:1 透传给 Orca），
 * B 类为 LingXi 专属扩展（统一收敛在 {@link LxExtensionEvent}，以 {@code lx.*} 命名空间区分）。</p>
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
        @JsonSubTypes.Type(value = AcpEvent.UserMessageChunk.class, name = "user_message_chunk"),
        @JsonSubTypes.Type(value = AcpEvent.AgentMessageChunk.class, name = "agent_message_chunk"),
        @JsonSubTypes.Type(value = AcpEvent.AgentThoughtChunk.class, name = "agent_thought_chunk"),
        @JsonSubTypes.Type(value = AcpEvent.ToolCallEvent.class, name = "tool_call"),
        @JsonSubTypes.Type(value = AcpEvent.ToolCallUpdateEvent.class, name = "tool_call_update"),
        @JsonSubTypes.Type(value = AcpEvent.PermissionRequest.class, name = "permission_request"),
        @JsonSubTypes.Type(value = AcpEvent.ElicitationRequest.class, name = "elicitation_request"),
        @JsonSubTypes.Type(value = AcpEvent.UsageUpdate.class, name = "usage_update"),
        @JsonSubTypes.Type(value = AcpEvent.TurnCompleted.class, name = "turn_completed"),
        @JsonSubTypes.Type(value = AcpEvent.LxExtensionEvent.class, name = "lx.extension")
})
public sealed interface AcpEvent permits
        AcpEvent.UserMessageChunk,
        AcpEvent.AgentMessageChunk,
        AcpEvent.AgentThoughtChunk,
        AcpEvent.ToolCallEvent,
        AcpEvent.ToolCallUpdateEvent,
        AcpEvent.PermissionRequest,
        AcpEvent.ElicitationRequest,
        AcpEvent.UsageUpdate,
        AcpEvent.TurnCompleted,
        AcpEvent.LxExtensionEvent {

    /** 用户消息回放分片：{@code session/load} 的历史回放专用，实时链路不再下发客户端已发的提问。 */
    record UserMessageChunk(String messageId, String text) implements AcpEvent {
    }

    /** 助手回复文本分片，携带稳定 {@code messageId} 防止气泡碎裂。 */
    record AgentMessageChunk(String messageId, String text) implements AcpEvent {
    }

    /** 助手思考流分片。 */
    record AgentThoughtChunk(String messageId, String text) implements AcpEvent {
    }

    /**
     * 工具调用开始或准备。
     *
     * <p>{@code locations}/{@code content} 是 ACP 标准的文件位置与差异内容，由工具入参投影而来；
     * 历史重放与实时使用同一份投影（见 {@code AcpToolCallProjection}）。</p>
     */
    record ToolCallEvent(String toolCallId, String name, String kind, String status, Object input,
                         List<ToolCallLocation> locations, List<ToolCallContent> content) implements AcpEvent {

        public ToolCallEvent(String toolCallId, String name, String kind, String status, Object input) {
            this(toolCallId, name, kind, status, input, List.of(), List.of());
        }

        public ToolCallEvent {
            locations = locations == null ? List.of() : List.copyOf(locations);
            content = content == null ? List.of() : List.copyOf(content);
        }
    }

    /** 工具调用状态更新（completed / failed / pending）。 */
    record ToolCallUpdateEvent(String toolCallId, String status, Object output) implements AcpEvent {
    }

    /** 权限审批请求：对应桌面弹窗或 Orca 审批推送。 */
    record PermissionRequest(String interactionId, String toolCallId, String title, Object payload) implements AcpEvent {
    }

    /** 结构化提问请求。 */
    record ElicitationRequest(String interactionId, String toolCallId, String prompt, Object schema) implements AcpEvent {
    }

    /** 上下文窗口用量：{@code used} 为当前上下文已用 token，{@code size} 为窗口上限 token（口径同 ACP usage_update）。 */
    record UsageUpdate(long used, long size) implements AcpEvent {
    }

    /** 轮次结束信号：{@code stopReason} 取 {@code end_turn / cancelled / error}。 */
    record TurnCompleted(String stopReason, String errorMessage) implements AcpEvent {
    }

    /** LingXi 专属扩展事件（如 {@code lx.file_edit_summary}、{@code lx.review_evidence}、{@code lx.subagent_route}）。 */
    record LxExtensionEvent(String name, Map<String, Object> data) implements AcpEvent {
    }
}
