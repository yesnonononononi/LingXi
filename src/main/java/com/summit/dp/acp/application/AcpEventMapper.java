package com.summit.dp.acp.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.compact.ContextUsageMetric;
import com.summit.core.conversation.event.*;
import com.summit.core.tool.ToolCallStatus;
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
    private final AcpToolCallProjection toolCallProjection;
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
                    toolCall(tool.getToolCallId(), tool.getToolName(), "preparing", null);
            case ToolCallStartEvent tool ->
                    toolCall(tool.getRequestId(), tool.getToolName(), "running", tool.getArgs());
            case ToolCallEndEvent tool ->
                    new AcpEvent.ToolCallUpdateEvent(tool.getRequestId(), endStatus(tool.resultStatus()), tool.getOutput());
            case ExecutionCompleteEvent ignored ->
                    new AcpEvent.TurnCompleted("end_turn", null);
            case ExecutionCancelledEvent ignored ->
                    new AcpEvent.TurnCompleted("cancelled", null);
            case ExecutionErrorEvent err ->
                    new AcpEvent.TurnCompleted("error", err.getErrMsg());
            case ContextUpdateEvent usage ->
                    mapContextUsage(usage);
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
            case "TOOL_CALL_PREPARE" -> toolCall(
                    textOrNull(node, "toolCallId"), textOrNull(node, "toolName"), "preparing", null);
            case "TOOL_CALL" -> toolCall(
                    textOrNull(node, "requestId"), textOrNull(node, "toolName"), "running", node.get("args"));
            case "TOOL_COMPLETED" -> new AcpEvent.ToolCallUpdateEvent(
                    textOrNull(node, "requestId"), "completed", node.get("output"));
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

    /** 工具调用事件：{@code kind}/{@code locations}/{@code content} 一律由投影给出，两处不各自判一遍。 */
    private AcpEvent toolCall(String toolCallId, String toolName, String status, Object args) {
        AcpToolCallProjection.Projection projection = toolCallProjection.project(toolName, args);
        return new AcpEvent.ToolCallEvent(toolCallId, toolName, projection.kind(), status, args,
                projection.locations(), projection.content());
    }

    /** 工具结束状态码：被拒／失败／超时／取消一律归为 {@code failed}，其余按已收尾处理。 */
    private static String endStatus(ToolCallStatus status) {
        if (status == ToolCallStatus.FAILED || status == ToolCallStatus.REJECTED
                || status == ToolCallStatus.TIMED_OUT || status == ToolCallStatus.CANCELLED) {
            return "failed";
        }
        return "completed";
    }

    private AcpEvent mapAiMessage(JsonNode node) {
        return new AcpEvent.LxExtensionEvent("lx.ai_message", toMap(node));
    }

    /**
     * 上下文窗口用量 → ACP {@code usage_update}，{@code used} 为上下文已用 token、{@code size} 为窗口上限。
     *
     * <p>上限取执行期生效的 {@code ContextWindow.inputTokens}（即设置行 {@code contextWindow} 档位换算），
     * 与设置页展示同一份数字。未配置窗口上限时 ACP 必填的 {@code size} 无从得出，退回扩展事件不臆造。</p>
     */
    private AcpEvent mapContextUsage(ContextUpdateEvent event) {
        ContextUsageMetric usage = event.getUsage();
        if (usage == null || usage.maxTokens() <= 0) {
            return new AcpEvent.LxExtensionEvent("lx.context_update", toMap(objectMapper.valueToTree(event)));
        }
        return new AcpEvent.UsageUpdate(usage.tokenCount(), usage.maxTokens());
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
