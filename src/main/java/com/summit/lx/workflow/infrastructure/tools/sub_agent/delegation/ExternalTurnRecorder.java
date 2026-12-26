package com.summit.lx.workflow.infrastructure.tools.sub_agent.delegation;

import cn.hutool.core.util.IdUtil;
import com.summit.core.conversation.api.ChatResponseEntity;
import com.summit.core.conversation.api.ToolCallRequest;
import com.summit.core.conversation.event.AgentMessageEvent;
import com.summit.core.conversation.event.AgentPartialTextEvent;
import com.summit.core.conversation.event.AgentPartialThinkingEvent;
import com.summit.core.conversation.event.RuntimeEventPublisher;
import com.summit.core.conversation.event.ToolCallEndEvent;
import com.summit.core.conversation.event.ToolCallStartEvent;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.core.conversation.message.ToolMessageEntity;
import com.summit.core.runtime.AgentStreamListener;
import com.summit.core.tool.ToolCallStatus;
import com.summit.lx.session.application.service.ConversationTranscriptService;
import com.summit.lx.toolcall.domain.model.ToolCallKeys;
import com.summit.lx.acp.application.port.AcpClient;
import lombok.extern.slf4j.Slf4j;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 外部 ACP 单轮产物记录器：按响应段管理思考、正文与工具调用身份，
 * 经 {@link AgentStreamListener} 按因果序分发流式分片与 {@link AgentMessageEvent} 收口事件，
 * 经 {@link RuntimeEventPublisher} 分发工具开始/结束事件，并在段收口或轮次结束时写入会话转录。
 */
@Slf4j
public final class ExternalTurnRecorder {

    static final int MAX_TOOL_CALL_ID_LENGTH = 128;
    static final int MAX_TOOL_NAME_LENGTH = 255;
    static final String FALLBACK_TOOL_NAME = "external_tool";

    private static final int HASH_HEX_LENGTH = 24;
    private static final AgentStreamListener NOOP_STREAM_LISTENER = new AgentStreamListener() {
        @Override
        public int order() {
            return 0;
        }
    };

    /**
     * 一轮外部子执行的事件与转录归属作用域。
     *
     * @param rootSessionId       根会话 ID
     * @param childSessionId      子会话 ID
     * @param childExecutionId    子执行数值 ID（用于构造本地工具 ID 前缀）
     * @param childExecutionIdStr 子执行字符串 ID
     * @param childTurnId         子轮次 ID
     * @param agentId             外部代理标识（写入流式分片事件）
     * @param eventMeta           事件归属元数据快照（含 rootSessionId / sessionId / turnId）
     */
    public record TurnScope(
            Long rootSessionId,
            Long childSessionId,
            long childExecutionId,
            String childExecutionIdStr,
            Long childTurnId,
            String agentId,
            Map<String, Object> eventMeta
    ) {
        public TurnScope {
            eventMeta = eventMeta == null ? Map.of() : Map.copyOf(eventMeta);
        }
    }

    /** 构建 {@link ExternalTurnRecorder} 的构建器。 */
    public static final class Builder {
        private RuntimeEventPublisher runtimeEvents;
        private AgentStreamListener streamListener = NOOP_STREAM_LISTENER;
        private ConversationTranscriptService transcriptService;
        private TurnScope scope;

        private Builder() {
        }

        public Builder runtimeEvents(RuntimeEventPublisher runtimeEvents) {
            this.runtimeEvents = runtimeEvents;
            return this;
        }

        public Builder streamListener(AgentStreamListener streamListener) {
            this.streamListener = streamListener == null ? NOOP_STREAM_LISTENER : streamListener;
            return this;
        }

        public Builder transcriptService(ConversationTranscriptService transcriptService) {
            this.transcriptService = transcriptService;
            return this;
        }

        public Builder scope(TurnScope scope) {
            this.scope = scope;
            return this;
        }

        public ExternalTurnRecorder build() {
            return new ExternalTurnRecorder(this);
        }
    }

    public static Builder builder() {
        return new Builder();
    }

    private static final class Segment {
        final String responseId;
        final StringBuilder text = new StringBuilder();
        final StringBuilder thinking = new StringBuilder();
        final List<ToolCallRequest> toolRequests = new ArrayList<>();
        final List<ToolMessageEntity> finishedToolMessages = new ArrayList<>();
        int nextRequestIndex = 0;
        /** 思考收口单向标记：由 {@link #settleThinking(Segment)} 或 {@link #settleSegmentContent(Segment)} 在首个正文、首条工具或正常收口时置位，随一次性段对象废弃，无需清除。 */
        boolean thinkingSettled = false;
        /** 正文收口单向标记：由 {@link #settleSegmentContent(Segment)} 在首条工具、正文后切段或正常收口时置位，随一次性段对象废弃，无需清除。 */
        boolean textSettled = false;
        boolean sealed = false;

        Segment(String responseId) {
            this.responseId = responseId;
        }

        boolean hasTools() {
            return !toolRequests.isEmpty();
        }

        boolean hasText() {
            return !text.isEmpty();
        }

        boolean hasThinking() {
            return !thinking.isEmpty();
        }
    }

    private static final class ToolIdentity {
        final String localId;
        final Segment segment;
        final int requestIndex;
        final String displayName;
        boolean completed;

        ToolIdentity(String localId, Segment segment, int requestIndex, String displayName) {
            this.localId = localId;
            this.segment = segment;
            this.requestIndex = requestIndex;
            this.displayName = displayName;
        }
    }

    private final RuntimeEventPublisher runtimeEvents;
    private final AgentStreamListener streamListener;
    private final ConversationTranscriptService transcriptService;
    private final TurnScope scope;
    /** 外部工具事件专用元数据：在轮次元数据基础上显式附带 ACP 来源标识。 */
    private final Map<String, Object> toolEventMeta;
    private final Map<String, ToolIdentity> identities = new HashMap<>();
    /** 当前未收口的活动响应段；仅在首个内容或工具到达时惰性创建，在切段或轮次收口时清空。 */
    private Segment activeSegment;
    /** 轮次收口单向标记：由 {@link #finish(boolean)} 置位后不再清除，拒绝新段与新工具，仅允许迟到工具终态补录。 */
    private boolean finished;

    private ExternalTurnRecorder(Builder builder) {
        this.runtimeEvents = Objects.requireNonNull(builder.runtimeEvents, "runtimeEvents");
        this.streamListener = Objects.requireNonNull(builder.streamListener, "streamListener");
        this.transcriptService = Objects.requireNonNull(builder.transcriptService, "transcriptService");
        this.scope = Objects.requireNonNull(builder.scope, "scope");
        this.toolEventMeta = buildToolEventMeta(this.scope.eventMeta());
    }

    private static Map<String, Object> buildToolEventMeta(Map<String, Object> baseMeta) {
        Map<String, Object> enriched = new LinkedHashMap<>(baseMeta);
        enriched.put(ToolCallKeys.EXTERNAL_SOURCE, Map.of(ToolCallKeys.SOURCE, ToolCallKeys.SOURCE_ACP));
        return Map.copyOf(enriched);
    }

    /** 记录一段正文分片，若当前段已发起过工具则先收口旧段并切到新段；首段正文前收口未完思考。返回本分片所属段 responseId。 */
    public synchronized String recordText(String chunk) {
        if (finished || chunk == null || chunk.isEmpty()) {
            return null;
        }
        Segment segment = ensureSegmentForText();
        settleThinking(segment);
        int offset = segment.text.length();
        segment.text.append(chunk);
        streamListener.onPartialText(new AgentPartialTextEvent(
                scope.agentId(),
                scope.childExecutionIdStr(),
                segment.responseId,
                chunk,
                offset,
                scope.eventMeta(),
                Instant.now()));
        return segment.responseId;
    }

    /** 记录一段思考分片，若当前段已发起过工具或已输出过正文则先收口旧段并切到新段；返回本分片所属段 responseId。 */
    public synchronized String recordThought(String chunk) {
        if (finished || chunk == null || chunk.isEmpty()) {
            return null;
        }
        Segment segment = ensureSegmentForThought();
        int offset = segment.thinking.length();
        segment.thinking.append(chunk);
        streamListener.onPartialThinking(new AgentPartialThinkingEvent(
                scope.agentId(),
                scope.childExecutionIdStr(),
                chunk,
                offset,
                segment.responseId,
                scope.eventMeta(),
                Instant.now()));
        return segment.responseId;
    }

    /** 记录一次工具调用开始并绑定到当前段；首条工具前收口当前段尚未结束的思考与正文，随后发布开始事件。 */
    public synchronized void start(AcpClient.ToolCallUpdate update) {
        if (finished || update == null || update.toolCallId() == null || update.toolCallId().isBlank()) {
            return;
        }
        String rawId = update.toolCallId();
        if (identities.containsKey(rawId)) {
            return;
        }
        if (activeSegment == null) {
            activeSegment = newSegment();
        }
        Segment segment = activeSegment;
        if (!segment.hasTools()) {
            settleSegmentContent(segment);
        }
        String localId = buildLocalId(rawId);
        int requestIndex = segment.nextRequestIndex++;
        String displayName = resolveDisplayName(update);
        identities.put(rawId, new ToolIdentity(localId, segment, requestIndex, displayName));
        segment.toolRequests.add(new ToolCallRequest(localId, displayName, requestIndex, update.rawInputJson()));

        runtimeEvents.onToolCall(new ToolCallStartEvent(
                localId,
                scope.childExecutionIdStr(),
                displayName,
                update.rawInputJson(),
                segment.responseId,
                toolEventMeta,
                requestIndex));
    }

    /** 记录一次工具调用结束；仍使用开始所属段的 responseId 与 requestIndex，并在段已收口时补写工具结果行。 */
    public synchronized void complete(AcpClient.ToolCallUpdate update) {
        if (update == null || update.toolCallId() == null || update.toolCallId().isBlank()) {
            return;
        }
        String rawId = update.toolCallId();
        ToolIdentity identity = identities.get(rawId);
        if (identity == null) {
            log.warn("收到未先开始记录的外部 ACP 工具完成事件，已忽略: executionId={}, rawToolCallId={}",
                    scope.childExecutionIdStr(), rawId);
            return;
        }
        if (identity.completed) {
            return;
        }
        identity.completed = true;

        Segment segment = identity.segment;
        ToolCallRequest request = segment.toolRequests.get(identity.requestIndex);
        String args = update.rawInputJson() != null ? update.rawInputJson() : request.arguments();
        if (!segment.sealed && request.arguments() == null && update.rawInputJson() != null) {
            segment.toolRequests.set(identity.requestIndex, request.withArguments(update.rawInputJson()));
        }

        ToolMessageEntity toolMessage = ToolMessageEntity.builder()
                .id(identity.localId)
                .name(identity.displayName)
                .toolOutput(update.rawOutputText())
                .isError(update.phase() == AcpClient.ToolCallPhase.FAILED)
                .build();
        if (!segment.sealed) {
            segment.finishedToolMessages.add(toolMessage);
        }

        runtimeEvents.onToolCallOutput(new ToolCallEndEvent(
                identity.localId,
                scope.childExecutionIdStr(),
                segment.responseId,
                identity.displayName,
                args,
                update.rawOutputText(),
                toolEventMeta,
                frameworkStatus(update.phase()),
                identity.requestIndex));

        if (segment.sealed) {
            transcriptService.appendToolResult(
                    scope.childSessionId(),
                    scope.rootSessionId(),
                    scope.childTurnId(),
                    toolMessage);
        }
    }

    /** 收口当前在飞段并结束本轮记录；异常/取消路径传入 {@code true} 以丢弃在飞正文与思考但保留工具请求与已完成工具行。 */
    public synchronized void finish(boolean dropInFlightText) {
        if (finished) {
            return;
        }
        finished = true;
        if (activeSegment == null) {
            return;
        }
        Segment closing = activeSegment;
        activeSegment = null;
        sealSegment(closing, dropInFlightText);
    }

    private Segment ensureSegmentForText() {
        if (activeSegment == null) {
            activeSegment = newSegment();
            return activeSegment;
        }
        if (activeSegment.hasTools()) {
            Segment closing = activeSegment;
            activeSegment = null;
            sealSegment(closing, false);
            activeSegment = newSegment();
        }
        return activeSegment;
    }

    private Segment ensureSegmentForThought() {
        if (activeSegment == null) {
            activeSegment = newSegment();
            return activeSegment;
        }
        // 工具或正文之后再次到达思考时必须切新段：旧思考已收口置 complete，同段追加会被前端丢弃，且无法保住真实时序。
        if (activeSegment.hasTools() || activeSegment.hasText()) {
            Segment closing = activeSegment;
            activeSegment = null;
            sealSegment(closing, false);
            activeSegment = newSegment();
        }
        return activeSegment;
    }

    private void settleThinking(Segment segment) {
        if (segment == null || !segment.hasThinking() || segment.thinkingSettled) {
            return;
        }
        segment.thinkingSettled = true;
        emitAiMessage(segment, null, segment.thinking.toString());
    }

    private void settleSegmentContent(Segment segment) {
        if (segment == null) {
            return;
        }
        String thinkingToSettle = segment.hasThinking() && !segment.thinkingSettled ? segment.thinking.toString() : null;
        String textToSettle = segment.hasText() && !segment.textSettled ? segment.text.toString() : null;
        if (thinkingToSettle == null && textToSettle == null) {
            return;
        }
        if (thinkingToSettle != null) {
            segment.thinkingSettled = true;
        }
        if (textToSettle != null) {
            segment.textSettled = true;
        }
        emitAiMessage(segment, textToSettle, thinkingToSettle);
    }

    private void emitAiMessage(Segment segment, String text, String thinking) {
        if (text == null && thinking == null) {
            return;
        }
        ChatResponseEntity response = ChatResponseEntity.builder()
                .responseId(segment.responseId)
                .aiMessageEntity(new AiMessageEntity(text, thinking, List.of()))
                .build();
        streamListener.onAiMessage(new AgentMessageEvent(
                response,
                scope.childExecutionIdStr(),
                segment.responseId,
                scope.eventMeta()));
    }

    private void sealSegment(Segment segment, boolean dropText) {
        if (segment.sealed) {
            return;
        }
        if (!dropText) {
            settleSegmentContent(segment);
        }
        String text = dropText ? null : blankToNull(segment.text.toString());
        String thinking = dropText ? null : blankToNull(segment.thinking.toString());
        List<ToolCallRequest> requests = List.copyOf(segment.toolRequests);
        if (text == null && thinking == null && requests.isEmpty()) {
            segment.sealed = true;
            return;
        }
        AiMessageEntity aiMessage = new AiMessageEntity(text, thinking, requests);
        transcriptService.appendRound(
                scope.childSessionId(),
                scope.rootSessionId(),
                scope.childTurnId(),
                aiMessage,
                List.copyOf(segment.finishedToolMessages),
                segment.responseId);
        // 落库成功后才标记已收口，避免 appendRound 抛错时迟到工具误走 appendToolResult 留下孤儿 TOOL 行。
        segment.sealed = true;
    }

    private static Segment newSegment() {
        return new Segment(String.valueOf(IdUtil.getSnowflakeNextId()));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private String buildLocalId(String rawId) {
        String prefix = "ext-tc-" + scope.childExecutionId() + "-";
        String candidate = prefix + rawId;
        if (candidate.length() <= MAX_TOOL_CALL_ID_LENGTH) {
            return candidate;
        }
        return prefix + sha256Prefix(rawId);
    }

    private static String sha256Prefix(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash).substring(0, HASH_HEX_LENGTH);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JVM 缺少 SHA-256 摘要算法", e);
        }
    }

    private static String resolveDisplayName(AcpClient.ToolCallUpdate update) {
        String candidate = firstNonBlank(update.name(), update.title(), update.kind());
        String trimmed = candidate.trim();
        if (trimmed.length() <= MAX_TOOL_NAME_LENGTH) {
            return trimmed;
        }
        return trimmed.substring(0, MAX_TOOL_NAME_LENGTH);
    }

    private static String firstNonBlank(String... candidates) {
        for (String candidate : candidates) {
            if (candidate != null && !candidate.isBlank()) {
                return candidate;
            }
        }
        return FALLBACK_TOOL_NAME;
    }

    private static ToolCallStatus frameworkStatus(AcpClient.ToolCallPhase phase) {
        if (phase == null) {
            return ToolCallStatus.FAILED;
        }
        return switch (phase) {
            case COMPLETED -> ToolCallStatus.COMPLETED;
            case CANCELLED -> ToolCallStatus.CANCELLED;
            case FAILED, STARTED -> ToolCallStatus.FAILED;
        };
    }
}
