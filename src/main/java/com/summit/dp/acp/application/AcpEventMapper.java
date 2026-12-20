package com.summit.dp.acp.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.compact.ContextUsageMetric;
import com.summit.core.conversation.event.*;
import com.summit.core.tool.ToolCallStatus;
import com.summit.dp.acp.application.AcpReplyTextProjection.Channel;
import com.summit.dp.acp.contract.AcpEvent;
import com.summit.dp.acp.contract.StreamEnvelope;
import com.summit.dp.shared.event.BlockEventType;
import com.summit.dp.shared.vo.block.Block;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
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
    private final AcpReplyTextProjection textProjection;
    private final ConcurrentHashMap<Long, AtomicLong> sequences = new ConcurrentHashMap<>();

    /**
     * 投影框架事件。未识别事件统一落入 {@code lx.extension}，不丢弃信息；
     * 正文／思考被水位判定为已下发过时返回 {@code null}（没有帧要发）。
     */
    public StreamEnvelope mapEvent(long rootSessionId, Event event) {
        if (event == null) {
            return null;
        }
        String turnId = event.executionId();
        AcpEvent mapped = switch (event) {
            case AgentPartialTextEvent text ->
                    replyText(rootSessionId, text.responseId(), text.content());
            case AgentPartialThinkingEvent thought ->
                    replyThinking(rootSessionId, thought.responseId(), thought.content());
            case AgentCompleteTextEvent text ->
                    settledText(rootSessionId, text.responseId(), text.content());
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
        return mapped == null ? null : wrap(rootSessionId, turnId, mapped);
    }

    /**
     * 投影业务侧发布的事件载荷（对齐 {@code RuntimeEventType} 线协议名与业务卡片事件名）。
     *
     * <p>一帧业务事件可以拆成多帧 ACP 事件：轮次块视图既保留原始扩展帧（轮次状态、用量、工具块），
     * 又把其中的正文与思考按水位补成标准分片 —— 上游不开流式时，正文只出现在这里。</p>
     */
    public List<StreamEnvelope> mapBusiness(long rootSessionId, String eventName, Object payload) {
        if (eventName == null || eventName.isBlank() || payload == null) {
            return List.of();
        }
        JsonNode node = objectMapper.valueToTree(payload);
        String turnId = textOrNull(node, "executionId");
        List<AcpEvent> mapped = switch (eventName) {
            case "PARTIAL_TEXT" -> single(replyText(
                    rootSessionId, textOrNull(node, "responseId"), textOrNull(node, "content")));
            case "PARTIAL_THINKING" -> single(replyThinking(
                    rootSessionId, textOrNull(node, "responseId"), textOrNull(node, "content")));
            case "COMPLETE_TEXT" -> single(settledText(
                    rootSessionId, textOrNull(node, "responseId"), textOrNull(node, "content")));
            case "AI_MESSAGE" -> replyMessage(rootSessionId, node);
            case BlockEventType.TURN_SNAPSHOT, BlockEventType.BLOCK_UPSERT ->
                    blockFrame(rootSessionId, eventName, node);
            case "TOOL_CALL_PREPARE" -> single(toolCall(
                    textOrNull(node, "toolCallId"), textOrNull(node, "toolName"), "preparing", null));
            case "TOOL_CALL" -> single(toolCall(
                    textOrNull(node, "requestId"), textOrNull(node, "toolName"), "running", node.get("args")));
            case "TOOL_COMPLETED" -> single(new AcpEvent.ToolCallUpdateEvent(
                    textOrNull(node, "requestId"), "completed", node.get("output")));
            case "CARD_PENDING" -> single(mapInteractionCard(node));
            case "EXECUTION_FAILED" -> single(new AcpEvent.TurnCompleted("error", textOrNull(node, "errMsg")));
            case "EXECUTION_COMPLETED" -> single(new AcpEvent.TurnCompleted("end_turn", null));
            case "EXECUTION_CANCELLED" -> single(new AcpEvent.TurnCompleted("cancelled", null));
            default -> single(new AcpEvent.LxExtensionEvent("lx." + eventName.toLowerCase(), toMap(node)));
        };
        return mapped.stream().map(event -> wrap(rootSessionId, turnId, event)).toList();
    }

    /** 清理已销毁会话的序号计数器与正文水位，避免内存无限增长。 */
    public void clearSession(long rootSessionId) {
        sequences.remove(rootSessionId);
        textProjection.clear(rootSessionId);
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

    /**
     * 流式正文分片：增量交给水位记账后下发。
     *
     * @return 应下发的分片；已判定重复或内容为空时返回 {@code null}
     */
    private AcpEvent replyText(long rootSessionId, String responseId, String delta) {
        String content = textProjection.takeDelta(rootSessionId, Channel.TEXT, responseId, delta);
        return content == null ? null : new AcpEvent.AgentMessageChunk(responseId, content);
    }

    /** 流式思考分片，与正文共用一份水位口径、各走各的通道。 */
    private AcpEvent replyThinking(long rootSessionId, String responseId, String delta) {
        String content = textProjection.takeDelta(rootSessionId, Channel.THINKING, responseId, delta);
        return content == null ? null : new AcpEvent.AgentThoughtChunk(responseId, content);
    }

    /** 完整正文：只补水位之后的尾巴，已随分片发过的不会再发。 */
    private AcpEvent settledText(long rootSessionId, String responseId, String text) {
        String remainder = textProjection.takeRemainder(rootSessionId, Channel.TEXT, responseId, text);
        return remainder == null ? null : new AcpEvent.AgentMessageChunk(responseId, remainder);
    }

    /** 完整思考：与完整正文同一条判定。 */
    private AcpEvent settledThinking(long rootSessionId, String responseId, String text) {
        String remainder = textProjection.takeRemainder(rootSessionId, Channel.THINKING, responseId, text);
        return remainder == null ? null : new AcpEvent.AgentThoughtChunk(responseId, remainder);
    }

    /**
     * 一轮模型回复的完整消息：思考与正文各走自己的水位。
     *
     * <p>上游不开流式时，正文与思考只在这帧里出现，因此这一帧就是非流式配置下的出字入口。</p>
     */
    private List<AcpEvent> replyMessage(long rootSessionId, JsonNode node) {
        String responseId = textOrNull(node, "responseId");
        List<AcpEvent> events = new ArrayList<>(2);
        addIfPresent(events, settledThinking(rootSessionId, responseId, textOrNull(node, "thinking")));
        addIfPresent(events, settledText(rootSessionId, responseId, textOrNull(node, "text")));
        return events;
    }

    /**
     * 轮次块视图帧（{@code TURN_SNAPSHOT} / {@code BLOCK_UPSERT}）：
     * 先保留原始扩展帧（轮次状态、用量、工具块等结构信息），
     * 再把其中正文与思考按水位补成标准分片。
     */
    private List<AcpEvent> blockFrame(long rootSessionId, String eventName, JsonNode node) {
        List<AcpEvent> events = new ArrayList<>();
        events.add(new AcpEvent.LxExtensionEvent("lx." + eventName.toLowerCase(), toMap(node)));
        for (JsonNode block : node.path("view").path("blocks")) {
            String type = textOrNull(block, "type");
            String text = textOrNull(block, "text");
            if (type == null || text == null) {
                continue;
            }
            String responseId = textOrNull(block, "responseId");
            switch (type) {
                case Block.TYPE_TEXT -> addIfPresent(events, settledText(rootSessionId, responseId, text));
                case Block.TYPE_THINKING -> addIfPresent(events, settledThinking(rootSessionId, responseId, text));
                // 工具块由工具事件通道投影（tool_call / tool_call_update），这里不重复。
                default -> {
                }
            }
        }
        return events;
    }

    private static List<AcpEvent> single(AcpEvent event) {
        return event == null ? List.of() : List.of(event);
    }

    private static void addIfPresent(List<AcpEvent> events, AcpEvent event) {
        if (event != null) {
            events.add(event);
        }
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
