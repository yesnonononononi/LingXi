package com.summit.lx.workflow.infrastructure.tools.sub_agent.delegation;

import cn.hutool.core.util.IdUtil;
import com.summit.core.conversation.api.ToolCallRequest;
import com.summit.core.conversation.event.RuntimeEventPublisher;
import com.summit.core.conversation.event.ToolCallEndEvent;
import com.summit.core.conversation.event.ToolCallStartEvent;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.core.conversation.message.ToolMessageEntity;
import com.summit.core.tool.ToolCallStatus;
import com.summit.lx.session.application.service.ConversationTranscriptService;
import com.summit.lx.workflow.application.acp.AcpClient;
import lombok.extern.slf4j.Slf4j;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 外部 ACP 单轮产物记录器：按响应段管理思考、正文与工具调用身份，
 * 经 {@link RuntimeEventPublisher} 分发工具开始/结束事件，并在段收口或轮次结束时写入会话转录。
 */
@Slf4j
final class ExternalTurnRecorder {

    static final int MAX_TOOL_CALL_ID_LENGTH = 128;
    static final int MAX_TOOL_NAME_LENGTH = 255;
    static final String FALLBACK_TOOL_NAME = "external_tool";

    private static final int HASH_HEX_LENGTH = 24;

    /**
     * 一轮外部子执行的事件与转录归属作用域。
     *
     * @param rootSessionId       根会话 ID
     * @param childSessionId      子会话 ID
     * @param childExecutionId    子执行数值 ID（用于构造本地工具 ID 前缀）
     * @param childExecutionIdStr 子执行字符串 ID
     * @param childTurnId         子轮次 ID
     * @param eventMeta           事件归属元数据快照（含 rootSessionId / sessionId / turnId）
     */
    record TurnScope(
            Long rootSessionId,
            Long childSessionId,
            long childExecutionId,
            String childExecutionIdStr,
            Long childTurnId,
            Map<String, Object> eventMeta
    ) {
        TurnScope {
            eventMeta = eventMeta == null ? Map.of() : Map.copyOf(eventMeta);
        }
    }

    private static final class Segment {
        final String responseId;
        final StringBuilder text = new StringBuilder();
        final StringBuilder thinking = new StringBuilder();
        final List<ToolCallRequest> toolRequests = new ArrayList<>();
        final List<ToolMessageEntity> finishedToolMessages = new ArrayList<>();
        int nextRequestIndex = 0;
        boolean sealed = false;

        Segment(String responseId) {
            this.responseId = responseId;
        }

        boolean hasTools() {
            return !toolRequests.isEmpty();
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
    private final ConversationTranscriptService transcriptService;
    private final TurnScope scope;
    private final Map<String, ToolIdentity> identities = new HashMap<>();
    /** 当前未收口的活动响应段；仅在首个内容或工具到达时惰性创建，在切段或轮次收口时清空。 */
    private Segment activeSegment;
    /** 轮次收口单向标记：由 {@link #finish(boolean)} 置位后不再清除，拒绝新段与新工具，仅允许迟到工具终态补录。 */
    private boolean finished;

    ExternalTurnRecorder(RuntimeEventPublisher runtimeEvents,
                         ConversationTranscriptService transcriptService,
                         TurnScope scope) {
        this.runtimeEvents = Objects.requireNonNull(runtimeEvents, "runtimeEvents");
        this.transcriptService = Objects.requireNonNull(transcriptService, "transcriptService");
        this.scope = Objects.requireNonNull(scope, "scope");
    }

    /** 记录一段正文分片，若当前段已发起过工具则先收口旧段并切到新段；返回本分片所属段 responseId。 */
    synchronized String recordText(String chunk) {
        if (finished || chunk == null || chunk.isEmpty()) {
            return null;
        }
        Segment segment = ensureSegmentForContent();
        segment.text.append(chunk);
        return segment.responseId;
    }

    /** 记录一段思考分片，若当前段已发起过工具则先收口旧段并切到新段；返回本分片所属段 responseId。 */
    synchronized String recordThought(String chunk) {
        if (finished || chunk == null || chunk.isEmpty()) {
            return null;
        }
        Segment segment = ensureSegmentForContent();
        segment.thinking.append(chunk);
        return segment.responseId;
    }

    /** 记录一次工具调用开始并绑定到当前段，随后经 {@link RuntimeEventPublisher} 发布开始事件。 */
    synchronized void start(AcpClient.ToolCallUpdate update) {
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
                scope.eventMeta(),
                requestIndex));
    }

    /** 记录一次工具调用结束；仍使用开始所属段的 responseId 与 requestIndex，并在段已收口时补写工具结果行。 */
    synchronized void complete(AcpClient.ToolCallUpdate update) {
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
                scope.eventMeta(),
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
    synchronized void finish(boolean dropInFlightText) {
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

    private Segment ensureSegmentForContent() {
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

    private void sealSegment(Segment segment, boolean dropText) {
        if (segment.sealed) {
            return;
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
