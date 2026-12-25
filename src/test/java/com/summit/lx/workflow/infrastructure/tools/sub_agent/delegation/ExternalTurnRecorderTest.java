package com.summit.lx.workflow.infrastructure.tools.sub_agent.delegation;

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
import com.summit.core.runtime.RuntimeListener;
import com.summit.core.tool.ToolCallStatus;
import com.summit.lx.execution.ExecutionEventMetadata;
import com.summit.lx.session.application.service.ConversationTranscriptService;
import com.summit.lx.acp.application.port.AcpClient.ToolCallPhase;
import com.summit.lx.acp.application.port.AcpClient.ToolCallUpdate;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class ExternalTurnRecorderTest {

    private static final class SpyRuntimeListener implements RuntimeListener {
        final List<ToolCallStartEvent> starts = new ArrayList<>();
        final List<ToolCallEndEvent> ends = new ArrayList<>();
        final List<String> timeline;

        SpyRuntimeListener() {
            this(new ArrayList<>());
        }

        SpyRuntimeListener(List<String> timeline) {
            this.timeline = timeline;
        }

        @Override
        public int order() {
            return 0;
        }

        @Override
        public void onToolCall(ToolCallStartEvent event) {
            starts.add(event);
            timeline.add("TOOL_CALL:" + event.getResponseId() + ":" + event.getRequestId());
        }

        @Override
        public void onToolCallOutput(ToolCallEndEvent event) {
            ends.add(event);
            timeline.add("TOOL_END:" + event.getResponseId() + ":" + event.getRequestId());
        }
    }

    private static final class SpyStreamListener implements AgentStreamListener {
        final List<AgentPartialThinkingEvent> thoughts = new ArrayList<>();
        final List<AgentPartialTextEvent> texts = new ArrayList<>();
        final List<AgentMessageEvent> aiMessages = new ArrayList<>();
        final List<String> timeline;

        SpyStreamListener(List<String> timeline) {
            this.timeline = timeline;
        }

        @Override
        public int order() {
            return 0;
        }

        @Override
        public void onPartialThinking(AgentPartialThinkingEvent event) {
            thoughts.add(event);
            timeline.add("PARTIAL_THINKING:" + event.responseId() + ":" + event.offset() + ":" + event.content());
        }

        @Override
        public void onPartialText(AgentPartialTextEvent event) {
            texts.add(event);
            timeline.add("PARTIAL_TEXT:" + event.responseId() + ":" + event.offset() + ":" + event.content());
        }

        @Override
        public void onAiMessage(AgentMessageEvent event) {
            aiMessages.add(event);
            AiMessageEntity ai = event.getChatResponseEntity().getAiMessageEntity();
            timeline.add("AI_MESSAGE:" + event.getResponseId() + ":text=" + ai.text() + ":thinking=" + ai.getThinking());
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void splitsSegmentsOnTextAfterToolBindsToolToOriginSegmentAndResetsRequestIndex() {
        SpyRuntimeListener spy = new SpyRuntimeListener();
        ConversationTranscriptService transcriptService = mock(ConversationTranscriptService.class);
        Map<String, Object> meta = ExecutionEventMetadata.ofSubAgent(100L, 1001L, 3001L, 600L, 1L, null, "Peer");
        ExternalTurnRecorder recorder = ExternalTurnRecorder.builder()
                .runtimeEvents(new RuntimeEventPublisher(List.of(spy)))
                .transcriptService(transcriptService)
                .scope(new ExternalTurnRecorder.TurnScope(100L, 1001L, 2001L, "2001", 3001L, "antigravity", meta))
                .build();

        String seg1ThoughtId = recorder.recordThought("plan 1");
        String seg1TextId = recorder.recordText("before");
        assertEquals(seg1ThoughtId, seg1TextId);
        assertTrue(seg1TextId.matches("[0-9]+"));

        recorder.start(new ToolCallUpdate("t1", "read_file", "Read", "read", ToolCallPhase.STARTED, "{\"p\":\"1\"}", null));
        recorder.start(new ToolCallUpdate("t2", "execute_command", "Run", "execute", ToolCallPhase.STARTED, "{\"cmd\":\"ls\"}", null));
        verifyNoInteractions(transcriptService);

        recorder.complete(new ToolCallUpdate("t1", "read_file", "Read", "read", ToolCallPhase.COMPLETED, null, "ok-1"));
        verifyNoInteractions(transcriptService);

        String seg2TextId = recorder.recordText("after");
        assertNotEquals(seg1TextId, seg2TextId);
        assertTrue(Long.parseLong(seg2TextId) > Long.parseLong(seg1TextId));

        ArgumentCaptor<AiMessageEntity> aiCaptor = ArgumentCaptor.forClass(AiMessageEntity.class);
        ArgumentCaptor<List<ToolMessageEntity>> toolMessagesCaptor = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<String> responseIdCaptor = ArgumentCaptor.forClass(String.class);
        verify(transcriptService, times(1)).appendRound(
                eq(1001L), eq(100L), eq(3001L),
                aiCaptor.capture(), toolMessagesCaptor.capture(), responseIdCaptor.capture());

        assertEquals(seg1TextId, responseIdCaptor.getValue());
        assertEquals("before", aiCaptor.getValue().text());
        assertEquals("plan 1", aiCaptor.getValue().getThinking());
        assertEquals(2, aiCaptor.getValue().getToolCalls().size());
        assertEquals(0, aiCaptor.getValue().getToolCalls().get(0).requestIndex());
        assertEquals(1, aiCaptor.getValue().getToolCalls().get(1).requestIndex());
        assertEquals(1, toolMessagesCaptor.getValue().size());
        assertEquals("ext-tc-2001-t1", toolMessagesCaptor.getValue().getFirst().getId());

        // 跨段完成的 t2 仍绑定段 1 的 responseId 与 requestIndex，并通过 appendToolResult 补行。
        recorder.complete(new ToolCallUpdate("t2", "execute_command", "Run", "execute", ToolCallPhase.FAILED, null, "boom"));
        assertEquals(2, spy.ends.size());
        assertEquals(seg1TextId, spy.ends.get(1).getResponseId());
        assertEquals(1, spy.ends.get(1).getRequestIndex());
        assertEquals(ToolCallStatus.FAILED, spy.ends.get(1).resultStatus());

        ArgumentCaptor<ToolMessageEntity> lateToolCaptor = ArgumentCaptor.forClass(ToolMessageEntity.class);
        verify(transcriptService, times(1)).appendToolResult(eq(1001L), eq(100L), eq(3001L), lateToolCaptor.capture());
        assertEquals("ext-tc-2001-t2", lateToolCaptor.getValue().getId());
        assertEquals("boom", lateToolCaptor.getValue().getToolOutput());
        assertTrue(lateToolCaptor.getValue().isError());

        // 段 2 的新工具 requestIndex 从 0 重新计数。
        recorder.start(new ToolCallUpdate("t3", "search", "Search", "search", ToolCallPhase.STARTED, null, null));
        recorder.complete(new ToolCallUpdate("t3", "search", "Search", "search", ToolCallPhase.COMPLETED, null, "found"));
        assertEquals(seg2TextId, spy.starts.get(2).getResponseId());
        assertEquals(0, spy.starts.get(2).getRequestIndex());
        assertEquals(seg2TextId, spy.ends.get(2).getResponseId());
        assertEquals(0, spy.ends.get(2).getRequestIndex());

        recorder.finish(false);
        recorder.finish(false);
        assertNull(recorder.recordText("ignored"));
        assertNull(recorder.recordThought("ignored"));
        recorder.start(new ToolCallUpdate("t4", "write_file", "Write", "write", ToolCallPhase.STARTED, null, null));
        assertEquals(3, spy.starts.size());

        ArgumentCaptor<AiMessageEntity> allAiCaptor = ArgumentCaptor.forClass(AiMessageEntity.class);
        ArgumentCaptor<List<ToolMessageEntity>> allToolMessagesCaptor = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<String> allResponseIdCaptor = ArgumentCaptor.forClass(String.class);
        verify(transcriptService, times(2)).appendRound(
                eq(1001L), eq(100L), eq(3001L),
                allAiCaptor.capture(), allToolMessagesCaptor.capture(), allResponseIdCaptor.capture());
        AiMessageEntity seg2Ai = allAiCaptor.getAllValues().get(1);
        assertEquals(seg2TextId, allResponseIdCaptor.getAllValues().get(1));
        assertEquals("after", seg2Ai.text());
        assertNull(seg2Ai.getThinking());
        assertEquals(1, seg2Ai.getToolCalls().size());
        assertEquals("ext-tc-2001-t3", seg2Ai.getToolCalls().getFirst().id());
        assertEquals(0, seg2Ai.getToolCalls().getFirst().requestIndex());
        assertEquals(1, allToolMessagesCaptor.getAllValues().get(1).size());
        assertEquals("ext-tc-2001-t3", allToolMessagesCaptor.getAllValues().get(1).getFirst().getId());
    }

    @Test
    @SuppressWarnings("unchecked")
    void lateToolCompletionAfterFinishStillEmitsEndEventAndAppendsToolResult() {
        SpyRuntimeListener spy = new SpyRuntimeListener();
        ConversationTranscriptService transcriptService = mock(ConversationTranscriptService.class);
        ExternalTurnRecorder recorder = ExternalTurnRecorder.builder()
                .runtimeEvents(new RuntimeEventPublisher(List.of(spy)))
                .transcriptService(transcriptService)
                .scope(new ExternalTurnRecorder.TurnScope(100L, 1002L, 2002L, "2002", 3002L, "antigravity", Map.of()))
                .build();

        recorder.start(new ToolCallUpdate("t1", "read_file", "Read", "read", ToolCallPhase.STARTED, "{}", null));
        String seg1Id = spy.starts.getFirst().getResponseId();
        recorder.finish(false);

        ArgumentCaptor<List<ToolMessageEntity>> toolMessagesCaptor = ArgumentCaptor.forClass(List.class);
        verify(transcriptService, times(1)).appendRound(
                eq(1002L), eq(100L), eq(3002L),
                org.mockito.ArgumentMatchers.any(AiMessageEntity.class), toolMessagesCaptor.capture(), eq(seg1Id));
        assertTrue(toolMessagesCaptor.getValue().isEmpty());

        recorder.complete(new ToolCallUpdate("t1", "read_file", "Read", "read", ToolCallPhase.COMPLETED, null, "late-ok"));
        recorder.complete(new ToolCallUpdate("t-unknown", "ghost", null, null, ToolCallPhase.FAILED, null, "err"));

        assertEquals(1, spy.ends.size());
        assertEquals(seg1Id, spy.ends.getFirst().getResponseId());
        assertEquals(0, spy.ends.getFirst().getRequestIndex());

        ArgumentCaptor<ToolMessageEntity> lateCaptor = ArgumentCaptor.forClass(ToolMessageEntity.class);
        verify(transcriptService, times(1)).appendToolResult(eq(1002L), eq(100L), eq(3002L), lateCaptor.capture());
        assertEquals("ext-tc-2002-t1", lateCaptor.getValue().getId());
        assertEquals("late-ok", lateCaptor.getValue().getToolOutput());
        assertFalse(lateCaptor.getValue().isError());
    }

    @Test
    @SuppressWarnings("unchecked")
    void dropInFlightTextClearsTextAndThinkingButPreservesToolRequestsAndMessages() {
        SpyRuntimeListener spy = new SpyRuntimeListener();
        ConversationTranscriptService transcriptService = mock(ConversationTranscriptService.class);
        ExternalTurnRecorder recorder = ExternalTurnRecorder.builder()
                .runtimeEvents(new RuntimeEventPublisher(List.of(spy)))
                .transcriptService(transcriptService)
                .scope(new ExternalTurnRecorder.TurnScope(100L, 1003L, 2003L, "2003", 3003L, "antigravity", Map.of()))
                .build();

        String segId = recorder.recordThought("partial thinking");
        recorder.recordText("partial text");
        recorder.start(new ToolCallUpdate("t1", "execute_command", "Run", "execute", ToolCallPhase.STARTED, null, null));
        recorder.complete(new ToolCallUpdate("t1", "execute_command", "Run", "execute", ToolCallPhase.FAILED, null, "failed"));
        recorder.finish(true);

        ArgumentCaptor<AiMessageEntity> aiCaptor = ArgumentCaptor.forClass(AiMessageEntity.class);
        ArgumentCaptor<List<ToolMessageEntity>> toolMessagesCaptor = ArgumentCaptor.forClass(List.class);
        verify(transcriptService, times(1)).appendRound(
                eq(1003L), eq(100L), eq(3003L),
                aiCaptor.capture(), toolMessagesCaptor.capture(), eq(segId));

        assertNull(aiCaptor.getValue().text());
        assertNull(aiCaptor.getValue().getThinking());
        assertEquals(1, aiCaptor.getValue().getToolCalls().size());
        assertEquals("ext-tc-2003-t1", aiCaptor.getValue().getToolCalls().getFirst().id());
        assertEquals(1, toolMessagesCaptor.getValue().size());
        assertTrue(toolMessagesCaptor.getValue().getFirst().isError());
    }

    @Test
    void skipsPersistingEmptyOrTextDroppedEmptySegments() {
        ConversationTranscriptService emptyTranscript = mock(ConversationTranscriptService.class);
        ExternalTurnRecorder emptyRecorder = ExternalTurnRecorder.builder()
                .runtimeEvents(new RuntimeEventPublisher(List.of()))
                .transcriptService(emptyTranscript)
                .scope(new ExternalTurnRecorder.TurnScope(100L, 1004L, 2004L, "2004", 3004L, "antigravity", Map.of()))
                .build();
        emptyRecorder.finish(false);
        verifyNoInteractions(emptyTranscript);

        ConversationTranscriptService droppedTranscript = mock(ConversationTranscriptService.class);
        ExternalTurnRecorder droppedRecorder = ExternalTurnRecorder.builder()
                .runtimeEvents(new RuntimeEventPublisher(List.of()))
                .transcriptService(droppedTranscript)
                .scope(new ExternalTurnRecorder.TurnScope(100L, 1005L, 2005L, "2005", 3005L, "antigravity", Map.of()))
                .build();
        droppedRecorder.recordThought("only thought");
        droppedRecorder.recordText("only text");
        droppedRecorder.finish(true);
        verifyNoInteractions(droppedTranscript);

        ConversationTranscriptService blankTranscript = mock(ConversationTranscriptService.class);
        ExternalTurnRecorder blankRecorder = ExternalTurnRecorder.builder()
                .runtimeEvents(new RuntimeEventPublisher(List.of()))
                .transcriptService(blankTranscript)
                .scope(new ExternalTurnRecorder.TurnScope(100L, 1006L, 2006L, "2006", 3006L, "antigravity", Map.of()))
                .build();
        blankRecorder.recordText("  \n");
        blankRecorder.finish(false);
        verify(blankTranscript, never()).appendRound(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void mapsStableLocalIdsHashesOversizedRawIdsTruncatesDisplayNameAndBackfillsArgs() throws Exception {
        SpyRuntimeListener spy = new SpyRuntimeListener();
        ConversationTranscriptService transcriptService = mock(ConversationTranscriptService.class);
        Map<String, Object> meta = ExecutionEventMetadata.ofSubAgent(100L, 1007L, 3007L, 600L, 1L, null, "Peer");
        ExternalTurnRecorder recorder = ExternalTurnRecorder.builder()
                .runtimeEvents(new RuntimeEventPublisher(List.of(spy)))
                .transcriptService(transcriptService)
                .scope(new ExternalTurnRecorder.TurnScope(100L, 1007L, 2007L, "2007", 3007L, "antigravity", meta))
                .build();

        String rawShort = "call-1";
        String rawLongA = "x".repeat(140) + "-A";
        String rawLongB = "x".repeat(140) + "-B";
        String overlongName = "  " + "n".repeat(300) + "  ";

        recorder.start(new ToolCallUpdate(rawShort, "read_file", "Read", "read", ToolCallPhase.STARTED, "{\"p\":\"a\"}", null));
        recorder.start(new ToolCallUpdate(rawShort, "read_file", "Read", "read", ToolCallPhase.STARTED, "{\"p\":\"a\"}", null));
        recorder.start(new ToolCallUpdate(rawLongA, null, "Long A", "execute", ToolCallPhase.STARTED, null, null));
        recorder.start(new ToolCallUpdate(rawLongB, null, "   ", "search", ToolCallPhase.STARTED, null, null));
        recorder.start(new ToolCallUpdate("c-long-name", overlongName, "Title", "read", ToolCallPhase.STARTED, null, null));
        recorder.start(new ToolCallUpdate("c-fallback", "  ", "", null, ToolCallPhase.STARTED, null, null));

        recorder.complete(new ToolCallUpdate(rawShort, "read_file", "Read", "read", ToolCallPhase.COMPLETED, null, "content"));
        recorder.complete(new ToolCallUpdate(rawLongA, null, "Long A", "execute", ToolCallPhase.FAILED, "{\"cmd\":\"ls\"}", "err"));
        recorder.complete(new ToolCallUpdate(rawLongB, null, null, "search", ToolCallPhase.CANCELLED, null, "cancelled"));
        recorder.complete(new ToolCallUpdate("c-unstarted", "ghost", null, null, ToolCallPhase.FAILED, null, "err"));
        recorder.finish(false);

        assertEquals(5, spy.starts.size(), "重复 start 不得分配第二个身份或重复发事件");
        assertEquals(3, spy.ends.size(), "未先 start 的 complete 必须忽略");

        String expectedLongAHash = sha256Prefix24(rawLongA);
        assertEquals("ext-tc-2007-call-1", spy.starts.get(0).getRequestId());
        assertEquals("ext-tc-2007-" + expectedLongAHash, spy.starts.get(1).getRequestId());
        assertTrue(spy.starts.get(1).getRequestId().length() <= ExternalTurnRecorder.MAX_TOOL_CALL_ID_LENGTH);
        assertNotEquals(spy.starts.get(1).getRequestId(), spy.starts.get(2).getRequestId());

        Map<String, Object> expectedToolMeta = new java.util.LinkedHashMap<>(meta);
        expectedToolMeta.put(com.summit.lx.toolcall.domain.model.ToolCallKeys.EXTERNAL_SOURCE,
                Map.of(com.summit.lx.toolcall.domain.model.ToolCallKeys.SOURCE,
                        com.summit.lx.toolcall.domain.model.ToolCallKeys.SOURCE_ACP));
        String responseId = spy.starts.getFirst().getResponseId();
        for (int i = 0; i < 3; i++) {
            assertEquals(i, spy.starts.get(i).getRequestIndex());
            assertEquals(i, spy.ends.get(i).getRequestIndex());
            assertEquals(spy.starts.get(i).getRequestId(), spy.ends.get(i).getRequestId());
            assertEquals(responseId, spy.starts.get(i).getResponseId());
            assertEquals(responseId, spy.ends.get(i).getResponseId());
            assertEquals("2007", spy.starts.get(i).getExecutionId());
            assertEquals("2007", spy.ends.get(i).getExecutionId());
            assertEquals(expectedToolMeta, spy.starts.get(i).getMetaData());
            assertEquals(expectedToolMeta, spy.ends.get(i).getMetaData());
        }

        assertEquals("read_file", spy.starts.get(0).getToolName());
        assertEquals("Long A", spy.starts.get(1).getToolName());
        assertEquals("search", spy.starts.get(2).getToolName());
        assertEquals(ExternalTurnRecorder.MAX_TOOL_NAME_LENGTH, spy.starts.get(3).getToolName().length());
        assertEquals(ExternalTurnRecorder.FALLBACK_TOOL_NAME, spy.starts.get(4).getToolName());

        assertEquals(ToolCallStatus.COMPLETED, spy.ends.get(0).resultStatus());
        assertEquals(ToolCallStatus.FAILED, spy.ends.get(1).resultStatus());
        assertEquals(ToolCallStatus.CANCELLED, spy.ends.get(2).resultStatus());
        assertEquals("{\"p\":\"a\"}", spy.ends.get(0).getArgs());
        assertEquals("{\"cmd\":\"ls\"}", spy.ends.get(1).getArgs());

        ArgumentCaptor<AiMessageEntity> aiCaptor = ArgumentCaptor.forClass(AiMessageEntity.class);
        ArgumentCaptor<List<ToolMessageEntity>> toolMessagesCaptor = ArgumentCaptor.forClass(List.class);
        verify(transcriptService, times(1)).appendRound(
                eq(1007L), eq(100L), eq(3007L),
                aiCaptor.capture(), toolMessagesCaptor.capture(), eq(responseId));

        List<ToolCallRequest> requests = aiCaptor.getValue().getToolCalls();
        assertEquals(5, requests.size());
        assertEquals("ext-tc-2007-call-1", requests.get(0).id());
        assertEquals(0, requests.get(0).requestIndex());
        assertEquals("{\"cmd\":\"ls\"}", requests.get(1).arguments());

        List<ToolMessageEntity> messages = toolMessagesCaptor.getValue();
        assertEquals(3, messages.size());
        assertEquals("ext-tc-2007-call-1", messages.get(0).getId());
        assertEquals("content", messages.get(0).getToolOutput());
        assertFalse(messages.get(0).isError());
        assertTrue(messages.get(1).isError());
        assertFalse(messages.get(2).isError());
    }

    @Test
    void settlesThinkingBeforeFirstToolAndDeduplicatesForSubsequentTools() {
        List<String> timeline = new ArrayList<>();
        SpyRuntimeListener runtimeSpy = new SpyRuntimeListener(timeline);
        SpyStreamListener streamSpy = new SpyStreamListener(timeline);
        ConversationTranscriptService transcriptService = mock(ConversationTranscriptService.class);
        ExternalTurnRecorder recorder = ExternalTurnRecorder.builder()
                .runtimeEvents(new RuntimeEventPublisher(List.of(runtimeSpy)))
                .streamListener(streamSpy)
                .transcriptService(transcriptService)
                .scope(new ExternalTurnRecorder.TurnScope(100L, 1008L, 2008L, "2008", 3008L, "antigravity", Map.of()))
                .build();

        String segId = recorder.recordThought("step A ");
        recorder.recordThought("step B");
        recorder.start(new ToolCallUpdate("t1", "read_file", "Read", "read", ToolCallPhase.STARTED, "{}", null));
        recorder.start(new ToolCallUpdate("t2", "run_command", "Run", "execute", ToolCallPhase.STARTED, "{}", null));
        recorder.finish(false);

        assertEquals(1, streamSpy.aiMessages.size());
        assertNull(streamSpy.aiMessages.getFirst().getChatResponseEntity().getMetrics());
        assertNull(streamSpy.aiMessages.getFirst().getChatResponseEntity().getTokenUsage());
        assertEquals(List.of(
                "PARTIAL_THINKING:" + segId + ":0:step A ",
                "PARTIAL_THINKING:" + segId + ":7:step B",
                "AI_MESSAGE:" + segId + ":text=null:thinking=step A step B",
                "TOOL_CALL:" + segId + ":ext-tc-2008-t1",
                "TOOL_CALL:" + segId + ":ext-tc-2008-t2"), timeline);
    }

    @Test
    void settlesThinkingBeforeTextAndTextBeforeToolInOrder() {
        List<String> timeline = new ArrayList<>();
        SpyRuntimeListener runtimeSpy = new SpyRuntimeListener(timeline);
        SpyStreamListener streamSpy = new SpyStreamListener(timeline);
        ConversationTranscriptService transcriptService = mock(ConversationTranscriptService.class);
        ExternalTurnRecorder recorder = ExternalTurnRecorder.builder()
                .runtimeEvents(new RuntimeEventPublisher(List.of(runtimeSpy)))
                .streamListener(streamSpy)
                .transcriptService(transcriptService)
                .scope(new ExternalTurnRecorder.TurnScope(100L, 1009L, 2009L, "2009", 3009L, "antigravity", Map.of()))
                .build();

        String segId = recorder.recordThought("think 1");
        recorder.recordText("body ");
        recorder.recordText("part");
        recorder.start(new ToolCallUpdate("t1", "read_file", "Read", "read", ToolCallPhase.STARTED, "{}", null));
        recorder.finish(false);

        assertEquals(List.of(
                "PARTIAL_THINKING:" + segId + ":0:think 1",
                "AI_MESSAGE:" + segId + ":text=null:thinking=think 1",
                "PARTIAL_TEXT:" + segId + ":0:body ",
                "PARTIAL_TEXT:" + segId + ":5:part",
                "AI_MESSAGE:" + segId + ":text=body part:thinking=null",
                "TOOL_CALL:" + segId + ":ext-tc-2009-t1"), timeline);
    }

    @Test
    void splitsSegmentOnThoughtAfterTextWithoutToolsAndSettlesPreviousText() {
        List<String> timeline = new ArrayList<>();
        SpyRuntimeListener runtimeSpy = new SpyRuntimeListener(timeline);
        SpyStreamListener streamSpy = new SpyStreamListener(timeline);
        ConversationTranscriptService transcriptService = mock(ConversationTranscriptService.class);
        ExternalTurnRecorder recorder = ExternalTurnRecorder.builder()
                .runtimeEvents(new RuntimeEventPublisher(List.of(runtimeSpy)))
                .streamListener(streamSpy)
                .transcriptService(transcriptService)
                .scope(new ExternalTurnRecorder.TurnScope(100L, 1010L, 2010L, "2010", 3010L, "antigravity", Map.of()))
                .build();

        String seg1Id = recorder.recordThought("t1");
        recorder.recordText("body1");
        String seg2Id = recorder.recordThought("t2");
        recorder.finish(false);

        assertNotEquals(seg1Id, seg2Id);
        assertTrue(Long.parseLong(seg2Id) > Long.parseLong(seg1Id));
        assertEquals(List.of(
                "PARTIAL_THINKING:" + seg1Id + ":0:t1",
                "AI_MESSAGE:" + seg1Id + ":text=null:thinking=t1",
                "PARTIAL_TEXT:" + seg1Id + ":0:body1",
                "AI_MESSAGE:" + seg1Id + ":text=body1:thinking=null",
                "PARTIAL_THINKING:" + seg2Id + ":0:t2",
                "AI_MESSAGE:" + seg2Id + ":text=null:thinking=t2"), timeline);

        ArgumentCaptor<String> responseIdCaptor = ArgumentCaptor.forClass(String.class);
        verify(transcriptService, times(2)).appendRound(
                eq(1010L), eq(100L), eq(3010L),
                org.mockito.ArgumentMatchers.any(AiMessageEntity.class),
                org.mockito.ArgumentMatchers.anyList(),
                responseIdCaptor.capture());
        assertEquals(List.of(seg1Id, seg2Id), responseIdCaptor.getAllValues());
    }

    @Test
    void doesNotEmitAiMessageOnAbortFinish() {
        List<String> timeline = new ArrayList<>();
        SpyStreamListener streamSpy = new SpyStreamListener(timeline);
        ConversationTranscriptService transcriptService = mock(ConversationTranscriptService.class);
        ExternalTurnRecorder recorder = ExternalTurnRecorder.builder()
                .runtimeEvents(new RuntimeEventPublisher(List.of()))
                .streamListener(streamSpy)
                .transcriptService(transcriptService)
                .scope(new ExternalTurnRecorder.TurnScope(100L, 1011L, 2011L, "2011", 3011L, "antigravity", Map.of()))
                .build();

        recorder.recordThought("aborting");
        recorder.finish(true);

        assertTrue(streamSpy.aiMessages.isEmpty());
        verifyNoInteractions(transcriptService);
    }

    @Test
    void settlesWhitespaceOnlyThinkingWhileSkippingEmptyTranscript() {
        List<String> timeline = new ArrayList<>();
        SpyRuntimeListener runtimeSpy = new SpyRuntimeListener(timeline);
        SpyStreamListener streamSpy = new SpyStreamListener(timeline);
        ConversationTranscriptService transcriptService = mock(ConversationTranscriptService.class);
        ExternalTurnRecorder recorder = ExternalTurnRecorder.builder()
                .runtimeEvents(new RuntimeEventPublisher(List.of(runtimeSpy)))
                .streamListener(streamSpy)
                .transcriptService(transcriptService)
                .scope(new ExternalTurnRecorder.TurnScope(100L, 1012L, 2012L, "2012", 3012L, "antigravity", Map.of()))
                .build();

        String segId = recorder.recordThought("\n");
        recorder.start(new ToolCallUpdate("t1", "read_file", "Read", "read", ToolCallPhase.STARTED, "{}", null));
        assertEquals(List.of(
                "PARTIAL_THINKING:" + segId + ":0:\n",
                "AI_MESSAGE:" + segId + ":text=null:thinking=\n",
                "TOOL_CALL:" + segId + ":ext-tc-2012-t1"), timeline);

        List<String> emptyTimeline = new ArrayList<>();
        SpyStreamListener emptyStreamSpy = new SpyStreamListener(emptyTimeline);
        ConversationTranscriptService emptyTranscript = mock(ConversationTranscriptService.class);
        ExternalTurnRecorder emptyRecorder = ExternalTurnRecorder.builder()
                .runtimeEvents(new RuntimeEventPublisher(List.of()))
                .streamListener(emptyStreamSpy)
                .transcriptService(emptyTranscript)
                .scope(new ExternalTurnRecorder.TurnScope(100L, 1013L, 2013L, "2013", 3013L, "antigravity", Map.of()))
                .build();

        String emptySegId = emptyRecorder.recordThought("   ");
        emptyRecorder.finish(false);
        assertEquals(List.of(
                "PARTIAL_THINKING:" + emptySegId + ":0:   ",
                "AI_MESSAGE:" + emptySegId + ":text=null:thinking=   "), emptyTimeline);
        verifyNoInteractions(emptyTranscript);
    }

    private static String sha256Prefix24(String value) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8))).substring(0, 24);
    }
}
