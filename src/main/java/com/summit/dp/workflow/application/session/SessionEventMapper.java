package com.summit.dp.workflow.application.session;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.conversation.event.*;
import com.summit.dp.workflow.application.session.contract.StreamEnvelope;
import com.summit.dp.workflow.application.session.contract.StreamEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 将内核运行时事件与业务事件投影为统一 {@link StreamEnvelope}。
 *
 * <p>为每个会话维护单调递增的 {@code seq}，并保留稳定的 {@code messageId} 与 {@code toolCallId}，
 * 避免多端渲染因缺少标识出现气泡碎裂。</p>
 */
@Component
@RequiredArgsConstructor
public class SessionEventMapper {

    private final ObjectMapper objectMapper;
    private final ConcurrentHashMap<Long, AtomicLong> sequences = new ConcurrentHashMap<>();

    /** 投影框架事件。未识别事件统一落入 {@code lx.extension}，不丢弃信息。 */
    public StreamEnvelope mapEvent(long rootSessionId, Event event) {
        if (event == null) {
            return null;
        }
        String turnId = resolveTurnId(event);
        StreamEvent mapped = switch (event) {
            case AgentPartialTextEvent text ->
                    new StreamEvent.AgentMessageChunk(text.responseId(), text.content());
            case AgentPartialThinkingEvent thought ->
                    new StreamEvent.AgentThoughtChunk(thought.responseId(), thought.content());
            case ToolCallPrepareEvent tool ->
                    new StreamEvent.ToolCallEvent(tool.getToolCallId(), tool.getToolName(), null, "preparing", null);
            case ToolCallStartEvent tool ->
                    new StreamEvent.ToolCallEvent(tool.getRequestId(), tool.getToolName(), null, "running", tool.getArgs());
            case ToolCallEndEvent tool ->
                    new StreamEvent.ToolCallUpdateEvent(tool.getRequestId(), "completed", tool.getOutput());
            case ExecutionCompleteEvent ignored ->
                    new StreamEvent.TurnCompleted("end_turn", null);
            case ExecutionCancelledEvent ignored ->
                    new StreamEvent.TurnCompleted("cancelled", null);
            case ExecutionErrorEvent err ->
                    new StreamEvent.TurnCompleted("error", err.getErrMsg());
            default -> {
                JsonNode tree = objectMapper.valueToTree(event);
                yield new StreamEvent.LxExtensionEvent("lx." + event.type().toLowerCase(), toMap(tree));
            }
        };
        return wrap(rootSessionId, turnId, mapped);
    }

    /** 投影业务侧发布的事件载荷（含 {@code AgentEventListener} 已加工后的渲染事件）。 */
    public StreamEnvelope mapBusiness(long rootSessionId, String eventName, Object payload) {
        if (eventName == null || eventName.isBlank() || payload == null) {
            return null;
        }
        JsonNode node = objectMapper.valueToTree(payload);
        String turnId = textOrNull(node, "executionId");
        StreamEvent mapped = switch (eventName) {
            case "AGENT_PARTIAL_TEXT" -> new StreamEvent.AgentMessageChunk(
                    textOrNull(node, "responseId"), textOrNull(node, "content"));
            case "AGENT_PARTIAL_THINKING" -> new StreamEvent.AgentThoughtChunk(
                    textOrNull(node, "responseId"), textOrNull(node, "content"));
            case "TOOL_CALL_PREPARE" -> new StreamEvent.ToolCallEvent(
                    textOrNull(node, "toolCallId"), textOrNull(node, "toolName"), null, "preparing", null);
            case "TOOL_CALL_START" -> new StreamEvent.ToolCallEvent(
                    textOrNull(node, "toolCallId"), textOrNull(node, "toolName"), null, "running", node.get("args"));
            case "TOOL_CALL_END" -> new StreamEvent.ToolCallUpdateEvent(
                    textOrNull(node, "toolCallId"), "completed", node.get("result"));
            case "CARD_PENDING" -> mapInteractionCard(node);
            case "EXECUTION_ERROR" -> new StreamEvent.TurnCompleted("error", textOrNull(node, "errMsg"));
            case "EXECUTION_COMPLETE" -> new StreamEvent.TurnCompleted("end_turn", null);
            case "EXECUTION_CANCELLED" -> new StreamEvent.TurnCompleted("cancelled", null);
            default -> new StreamEvent.LxExtensionEvent("lx." + eventName.toLowerCase(), toMap(node));
        };
        return wrap(rootSessionId, turnId, mapped);
    }

    /** 清理已销毁会话的序号计数器，避免内存无限增长。 */
    public void clearSession(long rootSessionId) {
        sequences.remove(rootSessionId);
    }

    private StreamEnvelope wrap(long rootSessionId, String turnId, StreamEvent event) {
        long seq = sequences.computeIfAbsent(rootSessionId, ignored -> new AtomicLong(0)).incrementAndGet();
        return new StreamEnvelope(seq, Long.toString(rootSessionId), turnId, Instant.now(), event);
    }

    private StreamEvent mapInteractionCard(JsonNode node) {
        String toolCallId = textOrNull(node, "toolCallId");
        String interactionId = toolCallId != null ? toolCallId : textOrNull(node, "id");
        String kind = textOrNull(node, "kind");
        if ("QUESTION".equalsIgnoreCase(kind) || "CHOICE".equalsIgnoreCase(kind)) {
            return new StreamEvent.ElicitationRequest(interactionId, toolCallId, textOrNull(node, "title"), node);
        }
        return new StreamEvent.PermissionRequest(interactionId, toolCallId, textOrNull(node, "title"), node);
    }

    private static String resolveTurnId(Event event) {
        return event.executionId();
    }

    private static String textOrNull(JsonNode node, String field) {
        if (node == null || !node.has(field) || node.get(field).isNull()) {
            return null;
        }
        return node.get(field).asText();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> toMap(JsonNode node) {
        if (node == null || !node.isObject()) {
            Map<String, Object> wrapped = new LinkedHashMap<>();
            if (node != null && !node.isNull()) {
                wrapped.put("value", objectMapper.convertValue(node, Object.class));
            }
            return wrapped;
        }
        return objectMapper.convertValue(node, Map.class);
    }
}
