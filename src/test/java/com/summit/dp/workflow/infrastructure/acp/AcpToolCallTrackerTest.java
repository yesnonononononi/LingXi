package com.summit.dp.workflow.infrastructure.acp;

import com.agentclientprotocol.sdk.spec.AcpSchema;
import com.summit.dp.workflow.application.acp.AcpClient.ToolCallPhase;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AcpToolCallTrackerTest {

    @Test
    void mergesNonNullFieldsWithoutErasingPreviousValues() {
        AcpToolCallTracker tracker = new AcpToolCallTracker();

        List<AcpToolCallTracker.Signal> pending = tracker.accept(new AcpSchema.ToolCall(
                null, "tc-1", "Run tests", "execute_command", AcpSchema.ToolKind.EXECUTE,
                AcpSchema.ToolCallStatus.PENDING, null, null, Map.of("cmd", "mvn test"), null, null));
        assertTrue(pending.isEmpty(), "pending 阶段不得发出开始信号");

        List<AcpToolCallTracker.Signal> silentMerge = tracker.accept(new AcpSchema.ToolCallUpdateNotification(
                null, "tc-1", "  ", null, null, null, null, null, null, null, null));
        assertTrue(silentMerge.isEmpty(), "省略 status 的增量帧只合并字段，不误发开始信号");

        List<AcpToolCallTracker.Signal> started = tracker.accept(new AcpSchema.ToolCallUpdateNotification(
                null, "tc-1", null, null, null, AcpSchema.ToolCallStatus.IN_PROGRESS,
                null, null, null, null, null));
        assertEquals(1, started.size());
        assertEquals(ToolCallPhase.STARTED, started.getFirst().phase());
        assertEquals("execute_command", started.getFirst().update().name());
        assertEquals("Run tests", started.getFirst().update().title());
        assertEquals("execute", started.getFirst().update().kind());
        assertEquals("{\"cmd\":\"mvn test\"}", started.getFirst().update().rawInputJson());
        assertNull(started.getFirst().update().rawOutputText());

        List<AcpToolCallTracker.Signal> duplicateStart = tracker.accept(new AcpSchema.ToolCallUpdateNotification(
                null, "tc-1", "Updated title", null, null, AcpSchema.ToolCallStatus.IN_PROGRESS,
                null, null, null, null, null));
        assertTrue(duplicateStart.isEmpty(), "重复 in_progress 不得重复发出开始信号");

        List<AcpToolCallTracker.Signal> completed = tracker.accept(new AcpSchema.ToolCallUpdateNotification(
                null, "tc-1", null, null, null, AcpSchema.ToolCallStatus.COMPLETED,
                null, null, null, "ok", null));
        assertEquals(1, completed.size());
        assertEquals(ToolCallPhase.COMPLETED, completed.getFirst().phase());
        assertEquals("execute_command", completed.getFirst().update().name());
        assertEquals("Updated title", completed.getFirst().update().title());
        assertEquals("execute", completed.getFirst().update().kind());
        assertEquals("{\"cmd\":\"mvn test\"}", completed.getFirst().update().rawInputJson());
        assertEquals("ok", completed.getFirst().update().rawOutputText());
    }

    @Test
    void extractsAndTruncatesRawOutputAndContentFallback() {
        AcpToolCallTracker tracker = new AcpToolCallTracker();

        // rawOutput 为对象时序列化为 JSON
        List<AcpToolCallTracker.Signal> objectOut = tracker.accept(new AcpSchema.ToolCall(
                null, "tc-obj", "Obj", "tool_obj", AcpSchema.ToolKind.OTHER,
                AcpSchema.ToolCallStatus.COMPLETED, null, null, null, Map.of("exit", 0), null));
        assertEquals(2, objectOut.size());
        assertEquals("{\"exit\":0}", objectOut.getLast().update().rawOutputText());

        // 恰好达到上限不截断
        String exact = "a".repeat(AcpToolCallTracker.MAX_RAW_OUTPUT_CHARS);
        List<AcpToolCallTracker.Signal> exactOut = tracker.accept(new AcpSchema.ToolCall(
                null, "tc-exact", "Exact", "tool_exact", AcpSchema.ToolKind.READ,
                AcpSchema.ToolCallStatus.COMPLETED, null, null, null, exact, null));
        assertEquals(exact, exactOut.getLast().update().rawOutputText());

        // rawOutput 超出上限时截断并追加统一后缀
        String oversized = "b".repeat(AcpToolCallTracker.MAX_RAW_OUTPUT_CHARS + 50);
        List<AcpToolCallTracker.Signal> truncatedRaw = tracker.accept(new AcpSchema.ToolCall(
                null, "tc-trunc-raw", "Trunc", "tool_trunc", AcpSchema.ToolKind.READ,
                AcpSchema.ToolCallStatus.COMPLETED, null, null, null, oversized, null));
        assertEquals(
                "b".repeat(AcpToolCallTracker.MAX_RAW_OUTPUT_CHARS) + AcpToolCallTracker.TRUNCATED_SUFFIX,
                truncatedRaw.getLast().update().rawOutputText());

        // rawOutput 为空时从 TextContent 与 Diff.path 提取并同样走截断逻辑
        String longText = "c".repeat(AcpToolCallTracker.MAX_RAW_OUTPUT_CHARS + 10);
        List<AcpToolCallTracker.Signal> fromContent = tracker.accept(new AcpSchema.ToolCall(
                null, "tc-content", "Diff", "edit_file", AcpSchema.ToolKind.EDIT,
                AcpSchema.ToolCallStatus.COMPLETED,
                List.of(
                        new AcpSchema.ToolCallContentBlock("content", new AcpSchema.TextContent(longText)),
                        new AcpSchema.ToolCallDiff("diff", "src/App.java", "old", "new")),
                null, null, null, null));
        String expectedContent = (longText + "\nsrc/App.java")
                .substring(0, AcpToolCallTracker.MAX_RAW_OUTPUT_CHARS) + AcpToolCallTracker.TRUNCATED_SUFFIX;
        assertEquals(expectedContent, fromContent.getLast().update().rawOutputText());
    }

    @Test
    void emitsPairedSignalsWhenFirstFrameIsTerminalAndIgnoresSubsequentFrames() {
        AcpToolCallTracker tracker = new AcpToolCallTracker();

        List<AcpToolCallTracker.Signal> pairCompleted = tracker.accept(new AcpSchema.ToolCall(
                null, "tc-fast-ok", "Fast", "read_file", AcpSchema.ToolKind.READ,
                AcpSchema.ToolCallStatus.COMPLETED, null, null, "{\"path\":\"a.txt\"}", "done", null));
        assertEquals(2, pairCompleted.size());
        assertEquals(ToolCallPhase.STARTED, pairCompleted.getFirst().phase());
        assertNull(pairCompleted.getFirst().update().rawOutputText());
        assertEquals(ToolCallPhase.COMPLETED, pairCompleted.getLast().phase());
        assertEquals("done", pairCompleted.getLast().update().rawOutputText());

        List<AcpToolCallTracker.Signal> pairFailed = tracker.accept(new AcpSchema.ToolCall(
                null, "tc-fast-fail", "Fail", "run", AcpSchema.ToolKind.EXECUTE,
                AcpSchema.ToolCallStatus.FAILED, null, null, null, "boom", null));
        assertEquals(2, pairFailed.size());
        assertEquals(ToolCallPhase.STARTED, pairFailed.getFirst().phase());
        assertEquals(ToolCallPhase.FAILED, pairFailed.getLast().phase());
        assertEquals("boom", pairFailed.getLast().update().rawOutputText());

        // 终态幂等：后续更新全部忽略
        assertTrue(tracker.accept(new AcpSchema.ToolCallUpdateNotification(
                null, "tc-fast-ok", "Late", null, null, AcpSchema.ToolCallStatus.FAILED,
                null, null, null, "late error", null)).isEmpty());
        assertTrue(tracker.accept(new AcpSchema.ToolCallUpdateNotification(
                null, "tc-fast-ok", "Late2", null, null, AcpSchema.ToolCallStatus.IN_PROGRESS,
                null, null, null, null, null)).isEmpty());
    }

    @Test
    void ignoresUnrecognizedStatusAndSettlesOnlyStartedUnfinishedCalls() {
        AcpToolCallTracker tracker = new AcpToolCallTracker();

        assertTrue(tracker.accept(new AcpSchema.ToolCall(
                null, "tc-unknown", "Unknown", "u", AcpSchema.ToolKind.OTHER,
                AcpSchema.ToolCallStatus.of("paused"), null, null, null, null, null)).isEmpty());

        tracker.accept(new AcpSchema.ToolCall(
                null, "tc-pending-only", "Pending", "p", AcpSchema.ToolKind.OTHER,
                AcpSchema.ToolCallStatus.PENDING, null, null, null, null, null));
        tracker.accept(new AcpSchema.ToolCall(
                null, "tc-open", "Open", "o", AcpSchema.ToolKind.EXECUTE,
                AcpSchema.ToolCallStatus.IN_PROGRESS, null, null, null, null, null));
        tracker.accept(new AcpSchema.ToolCall(
                null, "tc-done", "Done", "d", AcpSchema.ToolKind.READ,
                AcpSchema.ToolCallStatus.COMPLETED, null, null, null, "ok", null));

        List<AcpToolCallTracker.Signal> settled = tracker.settleOutstanding(ToolCallPhase.FAILED);
        assertEquals(1, settled.size(), "仅已开始且未收口的工具应补发兜底终态");
        assertEquals("tc-open", settled.getFirst().update().toolCallId());
        assertEquals(ToolCallPhase.FAILED, settled.getFirst().phase());

        // 兜底收口后迟到帧必须被忽略
        assertTrue(tracker.accept(new AcpSchema.ToolCallUpdateNotification(
                null, "tc-open", null, null, null, AcpSchema.ToolCallStatus.COMPLETED,
                null, null, null, "too late", null)).isEmpty());
        assertTrue(tracker.accept(new AcpSchema.ToolCall(
                null, "tc-after-settle", "Late", "l", AcpSchema.ToolKind.READ,
                AcpSchema.ToolCallStatus.IN_PROGRESS, null, null, null, null, null)).isEmpty());
        assertTrue(tracker.settleOutstanding(ToolCallPhase.CANCELLED).isEmpty());
    }
}
