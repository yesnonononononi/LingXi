package com.summit.lx.workflow.infrastructure.acp;

import com.agentclientprotocol.sdk.spec.AcpSchema;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.lx.workflow.application.acp.AcpClient;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 外部 ACP 单轮工具调用归并状态机：把 {@code tool_call} / {@code tool_call_update} 帧
 * 归并为应当对外发出的开始与终态信号序列，并在轮次结束时对未收口调用兜底。
 */
final class AcpToolCallTracker {

    static final int MAX_RAW_OUTPUT_CHARS = 20_000;
    static final String TRUNCATED_SUFFIX = "\n…(输出已截断)";

    private static final ObjectMapper DEFAULT_MAPPER = new ObjectMapper();

    /**
     * 对外发出的单条工具信号。
     *
     * @param phase  信号阶段（{@link AcpClient.ToolCallPhase#STARTED} 或终态）
     * @param update 归并后的工具快照
     */
    record Signal(AcpClient.ToolCallPhase phase, AcpClient.ToolCallUpdate update) {
    }

    /**
     * 两种 ACP 工具通知帧的归一化视图：初始帧与增量帧的字段集合完全一致，只在协议外层有差异。
     */
    private record ToolCallFrame(
            String toolCallId,
            String name,
            String title,
            AcpSchema.ToolKind kind,
            AcpSchema.ToolCallStatus status,
            Object rawInput,
            Object rawOutput,
            List<AcpSchema.ToolCallContent> content
    ) {
        /** 非工具通知帧返回 {@code null}。 */
        static ToolCallFrame of(AcpSchema.SessionUpdate update) {
            if (update instanceof AcpSchema.ToolCall call) {
                return new ToolCallFrame(call.toolCallId(), call.name(), call.title(), call.kind(),
                        call.status(), call.rawInput(), call.rawOutput(), call.content());
            }
            if (update instanceof AcpSchema.ToolCallUpdateNotification patch) {
                return new ToolCallFrame(patch.toolCallId(), patch.name(), patch.title(), patch.kind(),
                        patch.status(), patch.rawInput(), patch.rawOutput(), patch.content());
            }
            return null;
        }
    }

    private static final class ToolCallState {
        final String toolCallId;
        String name;
        String title;
        String kind;
        String rawInputJson;
        String rawOutputText;
        boolean started;

        ToolCallState(String toolCallId) {
            this.toolCallId = toolCallId;
        }
    }

    private final ObjectMapper objectMapper;
    /** 尚未到达终态的工具调用，按首次出现顺序保存。 */
    private final Map<String, ToolCallState> active = new LinkedHashMap<>();
    /** 已收口或已随轮次兜底关闭的原始 id；写入后不移除，保证终态幂等且迟到帧不会重开。 */
    private final Set<String> terminalIds = new HashSet<>();
    /** 轮次兜底收口标记：由 {@link #settleOutstanding} 置位，随本轮 tracker 销毁回收；置位后拒绝一切迟到帧。 */
    private boolean settled;

    AcpToolCallTracker() {
        this(DEFAULT_MAPPER);
    }

    AcpToolCallTracker(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
    }

    /** 接收一帧 ACP 会话更新并返回本次应发出的有序信号列表。 */
    synchronized List<Signal> accept(AcpSchema.SessionUpdate update) {
        if (settled || update == null) {
            return List.of();
        }
        ToolCallFrame frame = ToolCallFrame.of(update);
        if (frame == null) {
            return List.of();
        }
        String toolCallId = frame.toolCallId();
        if (toolCallId == null || toolCallId.isBlank() || terminalIds.contains(toolCallId)) {
            return List.of();
        }
        AcpSchema.ToolCallStatus status = frame.status();
        if (status != null && !isRecognizedStatus(status)) {
            return List.of();
        }

        ToolCallState state = active.computeIfAbsent(toolCallId, ToolCallState::new);
        mergeFields(state, frame);

        if (status == null || AcpSchema.ToolCallStatus.PENDING.equals(status)) {
            return List.of();
        }
        if (AcpSchema.ToolCallStatus.IN_PROGRESS.equals(status)) {
            if (state.started) {
                return List.of();
            }
            state.started = true;
            return List.of(new Signal(AcpClient.ToolCallPhase.STARTED, snapshot(state, AcpClient.ToolCallPhase.STARTED)));
        }

        AcpClient.ToolCallPhase terminalPhase = AcpSchema.ToolCallStatus.COMPLETED.equals(status)
                ? AcpClient.ToolCallPhase.COMPLETED : AcpClient.ToolCallPhase.FAILED;
        active.remove(toolCallId);
        terminalIds.add(toolCallId);
        if (!state.started) {
            state.started = true;
            return List.of(
                    new Signal(AcpClient.ToolCallPhase.STARTED, snapshot(state, AcpClient.ToolCallPhase.STARTED)),
                    new Signal(terminalPhase, snapshot(state, terminalPhase)));
        }
        return List.of(new Signal(terminalPhase, snapshot(state, terminalPhase)));
    }

    /** 轮次结束时对所有已开始但未收口的工具发出兜底终态，并锁死状态机拒收迟到帧。 */
    synchronized List<Signal> settleOutstanding(AcpClient.ToolCallPhase fallback) {
        Objects.requireNonNull(fallback, "fallback");
        settled = true;
        if (active.isEmpty()) {
            return List.of();
        }
        List<Signal> signals = new ArrayList<>(active.size());
        for (ToolCallState state : active.values()) {
            terminalIds.add(state.toolCallId);
            if (state.started) {
                signals.add(new Signal(fallback, snapshot(state, fallback)));
            }
        }
        active.clear();
        return List.copyOf(signals);
    }

    private void mergeFields(ToolCallState state, ToolCallFrame frame) {
        String name = nonBlankOrNull(frame.name());
        if (name != null) {
            state.name = name;
        }
        String title = nonBlankOrNull(frame.title());
        if (title != null) {
            state.title = title;
        }
        String kind = frame.kind() == null ? null : nonBlankOrNull(frame.kind().value());
        if (kind != null) {
            state.kind = kind;
        }
        if (frame.rawInput() != null) {
            String rawInputJson = serializeValue(frame.rawInput());
            if (rawInputJson != null && !rawInputJson.isBlank()) {
                state.rawInputJson = rawInputJson;
            }
        }
        String output = extractOutput(frame.rawOutput(), frame.content());
        if (output != null) {
            state.rawOutputText = truncateOutput(output);
        }
    }

    private String extractOutput(Object rawOutput, List<AcpSchema.ToolCallContent> content) {
        if (rawOutput != null) {
            return serializeValue(rawOutput);
        }
        if (content == null || content.isEmpty()) {
            return null;
        }
        List<String> parts = new ArrayList<>(content.size());
        for (AcpSchema.ToolCallContent item : content) {
            if (item instanceof AcpSchema.ToolCallContentBlock block
                    && block.content() instanceof AcpSchema.TextContent text) {
                if (text.text() != null && !text.text().isEmpty()) {
                    parts.add(text.text());
                }
            } else if (item instanceof AcpSchema.ToolCallDiff diff) {
                String path = nonBlankOrNull(diff.path());
                if (path != null) {
                    parts.add(path);
                }
            }
        }
        return parts.isEmpty() ? null : String.join("\n", parts);
    }

    private String serializeValue(Object value) {
        if (value instanceof String text) {
            return text;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ignored) {
            return String.valueOf(value);
        }
    }

    private static String truncateOutput(String text) {
        if (text.length() <= MAX_RAW_OUTPUT_CHARS) {
            return text;
        }
        return text.substring(0, MAX_RAW_OUTPUT_CHARS) + TRUNCATED_SUFFIX;
    }

    private static AcpClient.ToolCallUpdate snapshot(ToolCallState state, AcpClient.ToolCallPhase phase) {
        String output = phase == AcpClient.ToolCallPhase.STARTED ? null : state.rawOutputText;
        return new AcpClient.ToolCallUpdate(
                state.toolCallId, state.name, state.title, state.kind, phase, state.rawInputJson, output);
    }

    private static boolean isRecognizedStatus(AcpSchema.ToolCallStatus status) {
        return AcpSchema.ToolCallStatus.PENDING.equals(status)
                || AcpSchema.ToolCallStatus.IN_PROGRESS.equals(status)
                || AcpSchema.ToolCallStatus.COMPLETED.equals(status)
                || AcpSchema.ToolCallStatus.FAILED.equals(status);
    }

    private static String nonBlankOrNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
