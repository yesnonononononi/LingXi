package com.summit.dp.workflow.infrastructure.tools.sub_agent.delegation;

import com.summit.core.conversation.api.ToolCallRequest;
import com.summit.core.conversation.event.RuntimeEventPublisher;
import com.summit.core.conversation.event.ToolCallEndEvent;
import com.summit.core.conversation.event.ToolCallStartEvent;
import com.summit.core.conversation.message.ToolMessageEntity;
import com.summit.core.tool.ToolCallStatus;
import com.summit.dp.workflow.application.acp.AcpClient;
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
 * 外部 ACP 单轮工具调用记录器：负责把下游工具更新映射为本地工具身份、
 * 经 {@link RuntimeEventPublisher} 分发开始/结束事件，并累积用于轮次转录回放的请求与工具行。
 */
@Slf4j
final class ExternalToolCallRecorder {

    static final int MAX_TOOL_CALL_ID_LENGTH = 128;
    static final int MAX_TOOL_NAME_LENGTH = 255;
    static final String FALLBACK_TOOL_NAME = "external_tool";

    private static final int HASH_HEX_LENGTH = 24;

    /**
     * 一轮外部子执行的事件与转录归属作用域。
     *
     * @param childExecutionId    子执行数值 ID（用于构造本地工具 ID 前缀）
     * @param childExecutionIdStr 子执行字符串 ID
     * @param childTurnId         子轮次 ID
     * @param responseId          本轮雪花响应 ID（与事件及转录共享）
     * @param eventMeta           事件归属元数据快照（含 rootSessionId / sessionId / turnId）
     */
    record ToolCallScope(
            long childExecutionId,
            String childExecutionIdStr,
            Long childTurnId,
            String responseId,
            Map<String, Object> eventMeta
    ) {
        ToolCallScope {
            eventMeta = eventMeta == null ? Map.of() : Map.copyOf(eventMeta);
        }
    }

    private record ToolIdentity(String localId, int requestIndex, String displayName) {
    }

    private final RuntimeEventPublisher runtimeEvents;
    private final ToolCallScope scope;
    private final Map<String, ToolIdentity> identities = new HashMap<>();
    private final List<ToolCallRequest> toolRequests = new ArrayList<>();
    private final List<ToolMessageEntity> toolMessages = new ArrayList<>();
    private int nextRequestIndex = 0;

    ExternalToolCallRecorder(RuntimeEventPublisher runtimeEvents, ToolCallScope scope) {
        this.runtimeEvents = Objects.requireNonNull(runtimeEvents, "runtimeEvents");
        this.scope = Objects.requireNonNull(scope, "scope");
    }

    ToolCallScope scope() {
        return scope;
    }

    /** 记录一次工具调用开始并发布 {@link ToolCallStartEvent}。 */
    synchronized void start(AcpClient.ToolCallUpdate update) {
        if (update == null || update.toolCallId() == null || update.toolCallId().isBlank()) {
            return;
        }
        String rawId = update.toolCallId();
        if (identities.containsKey(rawId)) {
            return;
        }
        String localId = buildLocalId(rawId);
        int requestIndex = nextRequestIndex++;
        String displayName = resolveDisplayName(update);
        identities.put(rawId, new ToolIdentity(localId, requestIndex, displayName));
        toolRequests.add(new ToolCallRequest(localId, displayName, requestIndex, update.rawInputJson()));

        runtimeEvents.onToolCall(new ToolCallStartEvent(
                localId,
                scope.childExecutionIdStr(),
                displayName,
                update.rawInputJson(),
                scope.responseId(),
                scope.eventMeta(),
                requestIndex));
    }

    /** 记录一次工具调用结束并发布 {@link ToolCallEndEvent}。 */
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

        ToolCallRequest request = toolRequests.get(identity.requestIndex());
        String args = update.rawInputJson() != null ? update.rawInputJson() : request.arguments();
        if (request.arguments() == null && update.rawInputJson() != null) {
            toolRequests.set(identity.requestIndex(), request.withArguments(update.rawInputJson()));
        }

        toolMessages.add(ToolMessageEntity.builder()
                .id(identity.localId())
                .name(identity.displayName())
                .toolOutput(update.rawOutputText())
                .isError(update.phase() == AcpClient.ToolCallPhase.FAILED)
                .build());

        runtimeEvents.onToolCallOutput(new ToolCallEndEvent(
                identity.localId(),
                scope.childExecutionIdStr(),
                scope.responseId(),
                identity.displayName(),
                args,
                update.rawOutputText(),
                scope.eventMeta(),
                frameworkStatus(update.phase()),
                identity.requestIndex()));
    }

    /** 返回当前已记录的工具请求快照。 */
    synchronized List<ToolCallRequest> toolRequests() {
        return List.copyOf(toolRequests);
    }

    /** 返回当前已记录的工具结果消息快照。 */
    synchronized List<ToolMessageEntity> toolMessages() {
        return List.copyOf(toolMessages);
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
