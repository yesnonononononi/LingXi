package com.summit.dp.acp.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.conversation.event.*;
import com.summit.dp.acp.contract.AcpEvent;
import com.summit.dp.acp.contract.StreamEnvelope;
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
 * 避免上游客户端（如 Orca）因缺少标识出现气泡碎裂。</p>
 */
@Component
@RequiredArgsConstructor
public class AcpEventMapper {

    private final ObjectMapper objectMapper;
    private final ConcurrentHashMap<Long, AtomicLong> sequences = new ConcurrentHashMap<>();

    /** 投影框架事件。未识别事件统一落入 {@code lx.extension}，不丢弃信息。 */
    public StreamEnvelope mapEvent(long rootSessionId, Event event) {
        if (event == null) {
            return null;
        }
        String turnId = event.executionId();
        AcpEvent mapped = switch (event) {
            case AgentPartialTextEvent text ->
                    new AcpEvent.AgentMessageChunk(text.responseId(), text.content());
            case AgentPartialThinkingEvent thought ->
                    new AcpEvent.AgentThoughtChunk(thought.responseId(), thought.content());
            case ToolCallPrepareEvent tool ->
                    new AcpEvent.ToolCallEvent(tool.getToolCallId(), tool.getToolName(), null, "preparing", null);
            case ToolCallStartEvent tool ->
                    new AcpEvent.ToolCallEvent(tool.getRequestId(), tool.getToolName(), null, "running", tool.getArgs());
            case ToolCallEndEvent tool ->
                    new AcpEvent.ToolCallUpdateEvent(tool.getRequestId(), "completed", tool.getOutput());
            case ExecutionCompleteEvent ignored ->
                    new AcpEvent.TurnCompleted("end_turn", null);
            case ExecutionCancelledEvent ignored ->
                    new AcpEvent.TurnCompleted("cancelled", null);
            case ExecutionErrorEvent err ->
                    new AcpEvent.TurnCompleted("error", err.getErrMsg());
            default -> {
                JsonNode tree = objectMapper.valueToTree(event);
                yield new AcpEvent.LxExtensionEvent("lx." + event.type().toLowerCase(), toMap(tree));
            }
        };
        return wrap(rootSessionId, turnId, mapped);
    }

    /**
     * 投影业务侧发布的事件载荷（对齐 {@code RuntimeEventType} 线协议名与业务卡片事件名）。
     */
    public StreamEnvelope mapBusiness(long rootSessionId, String eventName, Object payload) {
        if (eventName == null || eventName.isBlank() || payload == null) {
            return null;
        }
        JsonNode node = objectMapper.valueToTree(payload);
        String turnId = textOrNull(node, "executionId");
        AcpEvent mapped = switch (eventName) {
            case "PARTIAL_TEXT" -> new AcpEvent.AgentMessageChunk(
                    textOrNull(node, "responseId"), textOrNull(node, "content"));
            case "PARTIAL_THINKING" -> new AcpEvent.AgentThoughtChunk(
                    textOrNull(node, "responseId"), textOrNull(node, "content"));
            case "TOOL_CALL_PREPARE" -> new AcpEvent.ToolCallEvent(
                    firstText(node, "toolCallId", "requestId"), textOrNull(node, "toolName"), null, "preparing", null);
            case "TOOL_CALL" -> new AcpEvent.ToolCallEvent(
                    firstText(node, "requestId", "toolCallId"), textOrNull(node, "toolName"), null, "running", node.get("args"));
            case "TOOL_COMPLETED" -> new AcpEvent.ToolCallUpdateEvent(
                    firstText(node, "requestId", "toolCallId"), "completed", firstNode(node, "output", "result"));
            case "AI_MESSAGE" -> mapAiMessage(node);
            case "CARD_PENDING" -> mapInteractionCard(node);
            case "EXECUTION_FAILED" -> new AcpEvent.TurnCompleted("error", textOrNull(node, "errMsg"));
            case "EXECUTION_COMPLETED" -> new AcpEvent.TurnCompleted("end_turn", null);
            case "EXECUTION_CANCELLED" -> new AcpEvent.TurnCompleted("cancelled", null);
            default -> new AcpEvent.LxExtensionEvent("lx." + eventName.toLowerCase(), toMap(node));
        };
        return wrap(rootSessionId, turnId, mapped);
    }

    /** 清理已销毁会话的序号计数器，避免内存无限增长。 */
    public void clearSession(long rootSessionId) {
        sequences.remove(rootSessionId);
    }

    private StreamEnvelope wrap(long rootSessionId, String turnId, AcpEvent event) {
        long seq = sequences.computeIfAbsent(rootSessionId, ignored -> new AtomicLong(0)).incrementAndGet();
        return new StreamEnvelope(seq, Long.toString(rootSessionId), turnId, Instant.now(), event);
    }

    private AcpEvent mapAiMessage(JsonNode node) {
        JsonNode usage = node.get("tokenUsage");
        if (usage != null && usage.isObject()) {
            return new AcpEvent.UsageUpdate(
                    longOrNull(usage, "inputTokenCount"),
                    longOrNull(usage, "outputTokenCount"),
                    longOrNull(usage, "cachedInputTokenCount"),
                    longOrNull(usage, "totalTokenCount"));
        }
        return new AcpEvent.LxExtensionEvent("lx.ai_message", toMap(node));
    }

    private AcpEvent mapInteractionCard(JsonNode node) {
        String toolCallId = textOrNull(node, "toolCallId");
        String interactionId = toolCallId != null ? toolCallId : textOrNull(node, "id");
        String kind = textOrNull(node, "kind");
        if ("QUESTION".equalsIgnoreCase(kind) || "CHOICE".equalsIgnoreCase(kind)) {
            return new AcpEvent.ElicitationRequest(interactionId, toolCallId, textOrNull(node, "title"), node);
        }
        return new AcpEvent.PermissionRequest(interactionId, toolCallId, textOrNull(node, "title"), node);
    }

    private static String firstText(JsonNode node, String primary, String fallback) {
        String value = textOrNull(node, primary);
        return value != null ? value : textOrNull(node, fallback);
    }

    private static JsonNode firstNode(JsonNode node, String primary, String fallback) {
        if (node == null) {
            return null;
        }
        JsonNode p = node.get(primary);
        if (p != null && !p.isNull()) {
            return p;
        }
        return node.get(fallback);
    }

    private static String textOrNull(JsonNode node, String field) {
        if (node == null || !node.has(field) || node.get(field).isNull()) {
            return null;
        }
        return node.get(field).asText();
    }

    private static Long longOrNull(JsonNode node, String field) {
        if (node == null || !node.has(field) || node.get(field).isNull()) {
            return null;
        }
        return node.get(field).asLong();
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
