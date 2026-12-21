package com.summit.dp.workflow.infrastructure.tools.sub_agent.delegation;

import com.summit.core.conversation.api.ToolCallRequest;
import com.summit.core.conversation.event.RuntimeEventPublisher;
import com.summit.core.conversation.event.ToolCallEndEvent;
import com.summit.core.conversation.event.ToolCallStartEvent;
import com.summit.core.conversation.message.ToolMessageEntity;
import com.summit.core.runtime.RuntimeListener;
import com.summit.core.tool.ToolCallStatus;
import com.summit.dp.execution.ExecutionEventMetadata;
import com.summit.dp.workflow.application.acp.AcpClient.ToolCallPhase;
import com.summit.dp.workflow.application.acp.AcpClient.ToolCallUpdate;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExternalToolCallRecorderTest {

    private static final class SpyRuntimeListener implements RuntimeListener {
        final List<ToolCallStartEvent> starts = new ArrayList<>();
        final List<ToolCallEndEvent> ends = new ArrayList<>();

        @Override
        public int order() {
            return 0;
        }

        @Override
        public void onToolCall(ToolCallStartEvent event) {
            starts.add(event);
        }

        @Override
        public void onToolCallOutput(ToolCallEndEvent event) {
            ends.add(event);
        }
    }

    @Test
    void mapsStableLocalIdsHashesOversizedRawIdsAndAssignsMonotonicRequestIndex() throws Exception {
        SpyRuntimeListener spy = new SpyRuntimeListener();
        Map<String, Object> meta = ExecutionEventMetadata.ofSubAgent(100L, 1001L, 3001L, 600L, 1L, null, "Peer");
        ExternalToolCallRecorder recorder = new ExternalToolCallRecorder(
                new RuntimeEventPublisher(List.of(spy)),
                new ExternalToolCallRecorder.ToolCallScope(2001L, "2001", 3001L, "900001", meta));

        String rawShort = "call-1";
        String rawLongA = "x".repeat(140) + "-A";
        String rawLongB = "x".repeat(140) + "-B";

        recorder.start(new ToolCallUpdate(rawShort, "read_file", "Read", "read", ToolCallPhase.STARTED, "{\"p\":\"a\"}", null));
        recorder.start(new ToolCallUpdate(rawShort, "read_file", "Read", "read", ToolCallPhase.STARTED, "{\"p\":\"a\"}", null));
        recorder.start(new ToolCallUpdate(rawLongA, null, "Long A", "execute", ToolCallPhase.STARTED, null, null));
        recorder.start(new ToolCallUpdate(rawLongB, null, "   ", "search", ToolCallPhase.STARTED, null, null));

        recorder.complete(new ToolCallUpdate(rawShort, "read_file", "Read", "read", ToolCallPhase.COMPLETED, null, "content"));
        recorder.complete(new ToolCallUpdate(rawLongA, null, "Long A", "execute", ToolCallPhase.FAILED, "{\"cmd\":\"ls\"}", "err"));
        recorder.complete(new ToolCallUpdate(rawLongB, null, null, "search", ToolCallPhase.CANCELLED, null, "cancelled"));

        assertEquals(3, spy.starts.size(), "重复 start 不得分配第二个身份或重复发事件");
        assertEquals(3, spy.ends.size());

        String expectedLongAHash = sha256Prefix24(rawLongA);
        assertEquals("ext-tc-2001-call-1", spy.starts.get(0).getRequestId());
        assertEquals("ext-tc-2001-" + expectedLongAHash, spy.starts.get(1).getRequestId());
        assertTrue(spy.starts.get(1).getRequestId().length() <= ExternalToolCallRecorder.MAX_TOOL_CALL_ID_LENGTH);
        assertNotEquals(spy.starts.get(1).getRequestId(), spy.starts.get(2).getRequestId());

        // requestIndex 单调递增且与 end 事件、ToolCallRequest 一致
        for (int i = 0; i < 3; i++) {
            assertEquals(i, spy.starts.get(i).getRequestIndex());
            assertEquals(i, spy.ends.get(i).getRequestIndex());
            assertEquals(spy.starts.get(i).getRequestId(), spy.ends.get(i).getRequestId());
            assertEquals("900001", spy.starts.get(i).getResponseId());
            assertEquals("900001", spy.ends.get(i).getResponseId());
            assertEquals("2001", spy.starts.get(i).getExecutionId());
            assertEquals("2001", spy.ends.get(i).getExecutionId());
            assertEquals(meta, spy.starts.get(i).getMetaData());
            assertEquals(meta, spy.ends.get(i).getMetaData());
        }

        // 展示名优先级与回退
        assertEquals("read_file", spy.starts.get(0).getToolName());
        assertEquals("Long A", spy.starts.get(1).getToolName());
        assertEquals("search", spy.starts.get(2).getToolName());

        // 状态映射
        assertEquals(ToolCallStatus.COMPLETED, spy.ends.get(0).resultStatus());
        assertEquals(ToolCallStatus.FAILED, spy.ends.get(1).resultStatus());
        assertEquals(ToolCallStatus.CANCELLED, spy.ends.get(2).resultStatus());

        // complete 回填缺失参数到 ToolCallRequest 与 ToolCallEndEvent
        assertEquals("{\"p\":\"a\"}", spy.ends.get(0).getArgs());
        assertEquals("{\"cmd\":\"ls\"}", spy.ends.get(1).getArgs());

        List<ToolCallRequest> requests = recorder.toolRequests();
        assertEquals(3, requests.size());
        assertEquals("ext-tc-2001-call-1", requests.get(0).id());
        assertEquals(0, requests.get(0).requestIndex());
        assertEquals("{\"cmd\":\"ls\"}", requests.get(1).arguments());

        List<ToolMessageEntity> messages = recorder.toolMessages();
        assertEquals(3, messages.size());
        assertEquals("ext-tc-2001-call-1", messages.get(0).getId());
        assertEquals("content", messages.get(0).getToolOutput());
        assertFalse(messages.get(0).isError());
        assertTrue(messages.get(1).isError());
        assertFalse(messages.get(2).isError());
    }

    @Test
    void fallsBackAndTruncatesDisplayNameAndIgnoresCompleteWithoutStart() {
        SpyRuntimeListener spy = new SpyRuntimeListener();
        ExternalToolCallRecorder recorder = new ExternalToolCallRecorder(
                new RuntimeEventPublisher(List.of(spy)),
                new ExternalToolCallRecorder.ToolCallScope(3002L, "3002", 4002L, "900002", Map.of()));

        String overlongName = "  " + "n".repeat(300) + "  ";
        recorder.start(new ToolCallUpdate("c-1", overlongName, "Title", "read", ToolCallPhase.STARTED, null, null));
        recorder.start(new ToolCallUpdate("c-2", "  ", "", null, ToolCallPhase.STARTED, null, null));
        recorder.complete(new ToolCallUpdate("c-unstarted", "ghost", null, null, ToolCallPhase.FAILED, null, "err"));

        assertEquals(2, spy.starts.size());
        assertEquals(0, spy.ends.size(), "未先 start 的 complete 必须忽略且不发结束事件");
        assertTrue(recorder.toolMessages().isEmpty());
        assertEquals(ExternalToolCallRecorder.MAX_TOOL_NAME_LENGTH, spy.starts.get(0).getToolName().length());
        assertEquals("external_tool", spy.starts.get(1).getToolName());
    }

    private static String sha256Prefix24(String value) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8))).substring(0, 24);
    }
}
