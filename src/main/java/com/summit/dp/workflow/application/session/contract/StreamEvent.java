package com.summit.dp.workflow.application.session.contract;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

import java.util.Map;

/**
 * 统一流式事件契约。
 *
 * <p>核心事件面向多端通用消费；LingXi 专属扩展统一收敛在 {@link LxExtensionEvent}，
 * 以 {@code lx.*} 命名空间区分。</p>
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
        @JsonSubTypes.Type(value = StreamEvent.AgentMessageChunk.class, name = "agent_message_chunk"),
        @JsonSubTypes.Type(value = StreamEvent.AgentThoughtChunk.class, name = "agent_thought_chunk"),
        @JsonSubTypes.Type(value = StreamEvent.ToolCallEvent.class, name = "tool_call"),
        @JsonSubTypes.Type(value = StreamEvent.ToolCallUpdateEvent.class, name = "tool_call_update"),
        @JsonSubTypes.Type(value = StreamEvent.PermissionRequest.class, name = "permission_request"),
        @JsonSubTypes.Type(value = StreamEvent.ElicitationRequest.class, name = "elicitation_request"),
        @JsonSubTypes.Type(value = StreamEvent.UsageUpdate.class, name = "usage_update"),
        @JsonSubTypes.Type(value = StreamEvent.TurnCompleted.class, name = "turn_completed"),
        @JsonSubTypes.Type(value = StreamEvent.LxExtensionEvent.class, name = "lx.extension")
})
public sealed interface StreamEvent permits
        StreamEvent.AgentMessageChunk,
        StreamEvent.AgentThoughtChunk,
        StreamEvent.ToolCallEvent,
        StreamEvent.ToolCallUpdateEvent,
        StreamEvent.PermissionRequest,
        StreamEvent.ElicitationRequest,
        StreamEvent.UsageUpdate,
        StreamEvent.TurnCompleted,
        StreamEvent.LxExtensionEvent {

    /** 助手回复文本分片，携带稳定 {@code messageId} 防止气泡碎裂。 */
    record AgentMessageChunk(String messageId, String text) implements StreamEvent {
    }

    /** 助手思考流分片。 */
    record AgentThoughtChunk(String messageId, String text) implements StreamEvent {
    }

    /** 工具调用开始或准备。 */
    record ToolCallEvent(String toolCallId, String name, String kind, String status, Object input) implements StreamEvent {
    }

    /** 工具调用状态更新（completed / failed / pending）。 */
    record ToolCallUpdateEvent(String toolCallId, String status, Object output) implements StreamEvent {
    }

    /** 权限审批请求：触发桌面弹窗或外部终端审批。 */
    record PermissionRequest(String interactionId, String toolCallId, String title, Object payload) implements StreamEvent {
    }

    /** 结构化提问请求。 */
    record ElicitationRequest(String interactionId, String toolCallId, String prompt, Object schema) implements StreamEvent {
    }

    /** Token 用量更新。 */
    record UsageUpdate(Long inputTokens, Long outputTokens, Long cachedTokens, Long totalTokens) implements StreamEvent {
    }

    /** 轮次结束信号：{@code stopReason} 取 {@code end_turn / cancelled / error}。 */
    record TurnCompleted(String stopReason, String errorMessage) implements StreamEvent {
    }

    /** LingXi 专属扩展事件（如 {@code lx.file_edit_summary}、{@code lx.review_evidence}、{@code lx.subagent_route}）。 */
    record LxExtensionEvent(String name, Map<String, Object> data) implements StreamEvent {
    }
}
