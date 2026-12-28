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
import com.summit.core.runtime.RuntimeListener;
import com.summit.core.tool.ToolCallStatus;
import com.summit.lx.acp.domain.AcpPeer;
import com.summit.lx.execution.ExecutionEventMetadata;
import com.summit.lx.execution.ExecutionStatusCodes;
import com.summit.lx.execution.application.service.ExecutionCheckpointService;
import com.summit.lx.session.application.service.ConversationTranscriptService;
import com.summit.lx.turn.application.service.ChatTurnService;
import com.summit.lx.acp.application.port.AcpClient;
import com.summit.lx.workflow.application.acp.ExternalTurnLifecycle;
import com.summit.lx.workflow.application.chat.SubSessionTurnRecorder;
import com.summit.lx.workflow.application.lifecycle.ExecutionLaunchGateway;
import com.summit.lx.workflow.application.lifecycle.ExecutionLaunchSpec;
import com.summit.lx.workflow.application.projection.TurnViewBroadcaster;
import com.summit.lx.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import com.summit.lx.workflow.infrastructure.lifecycle.SubExecutionLifecycle;
import com.summit.lx.workflow.infrastructure.listener.agent.AgentEventListener;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.session.SubSessionResolver;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.session.SubSessionTarget;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExternalAsyncDelegationSubmitterTest {

    @Test
    @SuppressWarnings("unchecked")
    void streamChunksResetOffsetsPerSegmentAndPersistEachSegment() {
        AcpClient acpClient = mock(AcpClient.class);
        SessionExecutionRegistry sessionExecutionRegistry = mock(SessionExecutionRegistry.class);
        SubSessionResolver subSessionResolver = mock(SubSessionResolver.class);
        SubSessionTurnRecorder subSessionTurnRecorder = mock(SubSessionTurnRecorder.class);
        ExecutionCheckpointService executionCheckpointService = mock(ExecutionCheckpointService.class);
        ChatTurnService chatTurnService = mock(ChatTurnService.class);
        ConversationTranscriptService transcriptService = mock(ConversationTranscriptService.class);
        TurnViewBroadcaster turnViewBroadcaster = mock(TurnViewBroadcaster.class);
        AgentEventListener agentEventListener = mock(AgentEventListener.class);
        SubExecutionLifecycle subExecutionLifecycle = mock(SubExecutionLifecycle.class);
        ExecutionLaunchGateway executionLaunchGateway = mock(ExecutionLaunchGateway.class);

        when(subSessionTurnRecorder.recordExternal(anyLong(), anyLong(), any(), anyString(), any(), anyString()))
                .thenReturn(3001L);
        when(sessionExecutionRegistry.tryStartChild("2001")).thenReturn(true);

        List<AgentPartialThinkingEvent> thinkingEvents = new ArrayList<>();
        List<AgentPartialTextEvent> textEvents = new ArrayList<>();
        List<AgentMessageEvent> aiMessages = new ArrayList<>();
        List<String> timeline = new ArrayList<>();
        doAnswer(inv -> {
            AgentPartialThinkingEvent event = inv.getArgument(0);
            thinkingEvents.add(event);
            timeline.add("PARTIAL_THINKING:" + event.responseId() + ":" + event.offset() + ":" + event.content());
            return null;
        }).when(agentEventListener).onPartialThinking(any());
        doAnswer(inv -> {
            AgentPartialTextEvent event = inv.getArgument(0);
            textEvents.add(event);
            timeline.add("PARTIAL_TEXT:" + event.responseId() + ":" + event.offset() + ":" + event.content());
            return null;
        }).when(agentEventListener).onPartialText(any());
        doAnswer(inv -> {
            AgentMessageEvent event = inv.getArgument(0);
            aiMessages.add(event);
            AiMessageEntity ai = event.getChatResponseEntity().getAiMessageEntity();
            timeline.add("AI_MESSAGE:" + event.getResponseId() + ":text=" + ai.text() + ":thinking=" + ai.getThinking());
            return null;
        }).when(agentEventListener).onAiMessage(any());

        List<ToolCallStartEvent> starts = new ArrayList<>();
        List<ToolCallEndEvent> ends = new ArrayList<>();
        RuntimeEventPublisher runtimeEventPublisher = new RuntimeEventPublisher(List.of(new RuntimeListener() {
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
            }
        }));

        when(acpClient.prompt(any(), any())).thenAnswer(inv -> {
            AcpClient.PromptCommand cmd = inv.getArgument(0);
            AcpClient.SessionUpdateListener listener = cmd.listener();
            listener.onThoughtChunk("I'm starting ");
            listener.onThoughtChunk("");
            listener.onThoughtChunk(null);
            listener.onThoughtChunk("检查代码");
            listener.onThoughtChunk("😀done");

            listener.onTextChunk("Step 1 ");
            listener.onTextChunk("");
            listener.onTextChunk("check");

            listener.onToolCall(new AcpClient.ToolCallUpdate(
                    "raw-1", "read_file", "Read", "read", AcpClient.ToolCallPhase.STARTED, "{\"p\":\"a\"}", null));
            listener.onToolCallCompleted(new AcpClient.ToolCallUpdate(
                    "raw-1", "read_file", "Read", "read", AcpClient.ToolCallPhase.COMPLETED, null, "ok"));

            listener.onThoughtChunk("Then ");
            listener.onThoughtChunk("wrap up");
            listener.onTextChunk("Note ");
            listener.onTextChunk("and summary");
            return new AcpClient.PromptOutcome(
                    "remote-1",
                    "end_turn",
                    "Step 1 checkNote and summary",
                    "ignored-thought",
                    null,
                    0);
        });

        doAnswer(inv -> {
            ExecutionLaunchSpec spec = inv.getArgument(0);
            spec.body().run();
            return null;
        }).when(executionLaunchGateway).submit(any());

        ExternalAsyncDelegationSubmitter submitter = new ExternalAsyncDelegationSubmitter(
                acpClient,
                sessionExecutionRegistry,
                subSessionResolver,
                subSessionTurnRecorder,
                executionCheckpointService,
                chatTurnService,
                transcriptService,
                agentEventListener,
                subExecutionLifecycle,
                executionLaunchGateway,
                runtimeEventPublisher,
                new ExternalTurnLifecycle(executionCheckpointService, chatTurnService, turnViewBroadcaster, agentEventListener));

        try {
            AcpPeer peer = AcpPeer.builder()
                    .peerKey("antigravity")
                    .name("Google Antigravity")
                    .command("agy")
                    .args(List.of("acp"))
                    .build();
            submitter.submit(new ExternalAsyncDelegationSubmitter.ExternalAsyncDelegationTask(
                    100L, 1001L, "/repo", 500L, 600L, 1L, 2001L,
                    SubSessionTarget.fresh("1001"), peer, "review diff", null, "/repo", "渲染语法+人设前缀"));

            ArgumentCaptor<AcpClient.SessionBootstrap> bootstrap = ArgumentCaptor.forClass(AcpClient.SessionBootstrap.class);
            verify(acpClient).prompt(any(), bootstrap.capture());
            assertEquals("渲染语法+人设前缀", bootstrap.getValue().initialSystemPrefix(),
                    "外部子代理的渲染语法与人设必须随首轮前缀交给 ACP 客户端");
            assertTrue(bootstrap.getValue().mcpServers().isEmpty(), "委派子会话不注入任何 MCP");

            assertEquals(5, thinkingEvents.size());
            String seg1Id = thinkingEvents.get(0).responseId();
            String seg2Id = thinkingEvents.get(3).responseId();
            assertNotEquals(seg1Id, seg2Id);

            assertEquals(seg1Id, thinkingEvents.get(1).responseId());
            assertEquals(seg1Id, thinkingEvents.get(2).responseId());
            assertEquals(0, thinkingEvents.get(0).offset());
            assertEquals("I'm starting ".length(), thinkingEvents.get(1).offset());
            assertEquals("I'm starting 检查代码".length(), thinkingEvents.get(2).offset());

            assertEquals(seg2Id, thinkingEvents.get(4).responseId());
            assertEquals(0, thinkingEvents.get(3).offset());
            assertEquals("Then ".length(), thinkingEvents.get(4).offset());

            assertEquals(4, textEvents.size());
            assertEquals(seg1Id, textEvents.get(0).responseId());
            assertEquals(seg1Id, textEvents.get(1).responseId());
            assertEquals(0, textEvents.get(0).offset());
            assertEquals("Step 1 ".length(), textEvents.get(1).offset());

            assertEquals(seg2Id, textEvents.get(2).responseId());
            assertEquals(seg2Id, textEvents.get(3).responseId());
            assertEquals(0, textEvents.get(2).offset());
            assertEquals("Note ".length(), textEvents.get(3).offset());

            assertEquals(1, starts.size());
            assertEquals(1, ends.size());
            assertEquals(seg1Id, starts.getFirst().getResponseId());
            assertEquals(0, starts.getFirst().getRequestIndex());
            assertEquals(seg1Id, ends.getFirst().getResponseId());
            assertEquals(0, ends.getFirst().getRequestIndex());

            assertEquals(4, aiMessages.size());
            for (AgentMessageEvent aiEvent : aiMessages) {
                assertNull(aiEvent.getChatResponseEntity().getMetrics());
                assertNull(aiEvent.getChatResponseEntity().getTokenUsage());
            }
            assertEquals(List.of(
                    "PARTIAL_THINKING:" + seg1Id + ":0:I'm starting ",
                    "PARTIAL_THINKING:" + seg1Id + ":13:检查代码",
                    "PARTIAL_THINKING:" + seg1Id + ":17:😀done",
                    "AI_MESSAGE:" + seg1Id + ":text=null:thinking=I'm starting 检查代码😀done",
                    "PARTIAL_TEXT:" + seg1Id + ":0:Step 1 ",
                    "PARTIAL_TEXT:" + seg1Id + ":7:check",
                    "AI_MESSAGE:" + seg1Id + ":text=Step 1 check:thinking=null",
                    "TOOL_CALL:" + seg1Id + ":ext-tc-2001-raw-1",
                    "PARTIAL_THINKING:" + seg2Id + ":0:Then ",
                    "PARTIAL_THINKING:" + seg2Id + ":5:wrap up",
                    "AI_MESSAGE:" + seg2Id + ":text=null:thinking=Then wrap up",
                    "PARTIAL_TEXT:" + seg2Id + ":0:Note ",
                    "PARTIAL_TEXT:" + seg2Id + ":5:and summary",
                    "AI_MESSAGE:" + seg2Id + ":text=Note and summary:thinking=null"), timeline);

            ArgumentCaptor<AiMessageEntity> messageCaptor = ArgumentCaptor.forClass(AiMessageEntity.class);
            ArgumentCaptor<List<ToolMessageEntity>> toolMessagesCaptor = ArgumentCaptor.forClass(List.class);
            ArgumentCaptor<String> responseIdCaptor = ArgumentCaptor.forClass(String.class);
            verify(transcriptService, times(2)).appendRound(
                    eq(1001L), eq(100L), eq(3001L),
                    messageCaptor.capture(), toolMessagesCaptor.capture(), responseIdCaptor.capture());

            assertEquals(List.of(seg1Id, seg2Id), responseIdCaptor.getAllValues());
            assertEquals("I'm starting 检查代码😀done", messageCaptor.getAllValues().get(0).getThinking());
            assertEquals("Step 1 check", messageCaptor.getAllValues().get(0).text());
            assertEquals(1, messageCaptor.getAllValues().get(0).getToolCalls().size());
            assertEquals(1, toolMessagesCaptor.getAllValues().get(0).size());

            assertEquals("Then wrap up", messageCaptor.getAllValues().get(1).getThinking());
            assertEquals("Note and summary", messageCaptor.getAllValues().get(1).text());
            assertTrue(messageCaptor.getAllValues().get(1).getToolCalls().isEmpty());
            assertTrue(toolMessagesCaptor.getAllValues().get(1).isEmpty());

            var checkpointOrder = org.mockito.Mockito.inOrder(executionCheckpointService);
            checkpointOrder.verify(executionCheckpointService).save(write(2001L, 1001L, ExecutionStatusCodes.CREATED));
            checkpointOrder.verify(executionCheckpointService).save(write(2001L, 1001L, ExecutionStatusCodes.RUNNING));
            checkpointOrder.verify(executionCheckpointService).save(write(2001L, 1001L, ExecutionStatusCodes.COMPLETED));
            checkpointOrder.verify(executionCheckpointService).clearClosurePending(2001L);
        } finally {
            submitter.close();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void persistsToolOnlyRoundWithMatchingEventIdentityAndMetadata() {
        AcpClient acpClient = mock(AcpClient.class);
        SessionExecutionRegistry sessionExecutionRegistry = mock(SessionExecutionRegistry.class);
        SubSessionResolver subSessionResolver = mock(SubSessionResolver.class);
        SubSessionTurnRecorder subSessionTurnRecorder = mock(SubSessionTurnRecorder.class);
        ExecutionCheckpointService executionCheckpointService = mock(ExecutionCheckpointService.class);
        ChatTurnService chatTurnService = mock(ChatTurnService.class);
        ConversationTranscriptService transcriptService = mock(ConversationTranscriptService.class);
        TurnViewBroadcaster turnViewBroadcaster = mock(TurnViewBroadcaster.class);
        AgentEventListener agentEventListener = mock(AgentEventListener.class);
        SubExecutionLifecycle subExecutionLifecycle = mock(SubExecutionLifecycle.class);
        ExecutionLaunchGateway executionLaunchGateway = mock(ExecutionLaunchGateway.class);

        when(subSessionTurnRecorder.recordExternal(anyLong(), anyLong(), any(), anyString(), any(), anyString()))
                .thenReturn(3002L);
        when(sessionExecutionRegistry.tryStartChild("2002")).thenReturn(true);

        List<ToolCallStartEvent> starts = new ArrayList<>();
        List<ToolCallEndEvent> ends = new ArrayList<>();
        RuntimeEventPublisher runtimeEventPublisher = new RuntimeEventPublisher(List.of(new RuntimeListener() {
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
        }));

        when(acpClient.prompt(any(), any())).thenAnswer(inv -> {
            AcpClient.PromptCommand cmd = inv.getArgument(0);
            AcpClient.SessionUpdateListener listener = cmd.listener();
            listener.onToolCall(new AcpClient.ToolCallUpdate(
                    "raw-1", "read_file", "Read", "read", AcpClient.ToolCallPhase.STARTED, "{\"path\":\"README.md\"}", null));
            listener.onToolCallCompleted(new AcpClient.ToolCallUpdate(
                    "raw-1", "read_file", "Read", "read", AcpClient.ToolCallPhase.COMPLETED, null, "ok"));
            return new AcpClient.PromptOutcome("remote-2", "end_turn", "", null, null, 0);
        });

        doAnswer(inv -> {
            ExecutionLaunchSpec spec = inv.getArgument(0);
            spec.body().run();
            return null;
        }).when(executionLaunchGateway).submit(any());

        ExternalAsyncDelegationSubmitter submitter = new ExternalAsyncDelegationSubmitter(
                acpClient,
                sessionExecutionRegistry,
                subSessionResolver,
                subSessionTurnRecorder,
                executionCheckpointService,
                chatTurnService,
                transcriptService,
                agentEventListener,
                subExecutionLifecycle,
                executionLaunchGateway,
                runtimeEventPublisher,
                new ExternalTurnLifecycle(executionCheckpointService, chatTurnService, turnViewBroadcaster, agentEventListener));

        try {
            AcpPeer peer = AcpPeer.builder()
                    .peerKey("antigravity")
                    .name("Google Antigravity")
                    .command("agy")
                    .args(List.of("acp"))
                    .build();
            submitter.submit(new ExternalAsyncDelegationSubmitter.ExternalAsyncDelegationTask(
                    100L, 1002L, "/repo", 500L, 600L, 1L, 2002L,
                    SubSessionTarget.fresh("1002"), peer, "inspect readme", null, "/repo", null));

            assertEquals(1, starts.size());
            assertEquals(1, ends.size());
            ToolCallStartEvent startEvent = starts.getFirst();
            ToolCallEndEvent endEvent = ends.getFirst();
            assertEquals("100", startEvent.getMetaData().get(ExecutionEventMetadata.ROOT_SESSION_ID));
            assertEquals("1002", startEvent.getMetaData().get(ExecutionEventMetadata.SESSION_ID));
            assertEquals("3002", startEvent.getMetaData().get(ExecutionEventMetadata.TURN_ID));
            assertEquals(ToolCallStatus.COMPLETED, endEvent.resultStatus());
            assertEquals(startEvent.getResponseId(), endEvent.getResponseId());

            ArgumentCaptor<AiMessageEntity> aiCaptor = ArgumentCaptor.forClass(AiMessageEntity.class);
            ArgumentCaptor<List<ToolMessageEntity>> toolMessagesCaptor = ArgumentCaptor.forClass(List.class);
            verify(transcriptService, times(1)).appendRound(
                    eq(1002L), eq(100L), eq(3002L),
                    aiCaptor.capture(), toolMessagesCaptor.capture(), eq(startEvent.getResponseId()));

            assertNull(aiCaptor.getValue().text());
            assertNull(aiCaptor.getValue().getThinking());
            List<ToolCallRequest> requests = aiCaptor.getValue().getToolCalls();
            assertEquals(1, requests.size());
            assertEquals(startEvent.getRequestId(), requests.getFirst().id());
            assertEquals(startEvent.getRequestIndex(), requests.getFirst().requestIndex());
            assertEquals(1, toolMessagesCaptor.getValue().size());
            assertEquals(startEvent.getRequestId(), toolMessagesCaptor.getValue().getFirst().getId());
        } finally {
            submitter.close();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void persistsCollectedToolRoundOnceWhenPromptThrows() {
        AcpClient acpClient = mock(AcpClient.class);
        SessionExecutionRegistry sessionExecutionRegistry = mock(SessionExecutionRegistry.class);
        SubSessionResolver subSessionResolver = mock(SubSessionResolver.class);
        SubSessionTurnRecorder subSessionTurnRecorder = mock(SubSessionTurnRecorder.class);
        ExecutionCheckpointService executionCheckpointService = mock(ExecutionCheckpointService.class);
        ChatTurnService chatTurnService = mock(ChatTurnService.class);
        ConversationTranscriptService transcriptService = mock(ConversationTranscriptService.class);
        TurnViewBroadcaster turnViewBroadcaster = mock(TurnViewBroadcaster.class);
        AgentEventListener agentEventListener = mock(AgentEventListener.class);
        SubExecutionLifecycle subExecutionLifecycle = mock(SubExecutionLifecycle.class);
        ExecutionLaunchGateway executionLaunchGateway = mock(ExecutionLaunchGateway.class);

        when(subSessionTurnRecorder.recordExternal(anyLong(), anyLong(), any(), anyString(), any(), anyString()))
                .thenReturn(3003L);
        when(sessionExecutionRegistry.tryStartChild("2003")).thenReturn(true);

        List<ToolCallEndEvent> ends = new ArrayList<>();
        RuntimeEventPublisher runtimeEventPublisher = new RuntimeEventPublisher(List.of(new RuntimeListener() {
            @Override
            public int order() {
                return 0;
            }

            @Override
            public void onToolCallOutput(ToolCallEndEvent event) {
                ends.add(event);
            }
        }));

        when(acpClient.prompt(any(), any())).thenAnswer(inv -> {
            AcpClient.PromptCommand cmd = inv.getArgument(0);
            AcpClient.SessionUpdateListener listener = cmd.listener();
            listener.onThoughtChunk("streaming thought");
            listener.onTextChunk("streaming partial");
            listener.onToolCall(new AcpClient.ToolCallUpdate(
                    "raw-err", "execute_command", "Run", "execute", AcpClient.ToolCallPhase.STARTED, null, null));
            listener.onToolCallCompleted(new AcpClient.ToolCallUpdate(
                    "raw-err", "execute_command", "Run", "execute", AcpClient.ToolCallPhase.FAILED, null, "broken"));
            throw new IllegalStateException("downstream crashed");
        });

        doAnswer(inv -> {
            ExecutionLaunchSpec spec = inv.getArgument(0);
            spec.body().run();
            return null;
        }).when(executionLaunchGateway).submit(any());

        ExternalAsyncDelegationSubmitter submitter = new ExternalAsyncDelegationSubmitter(
                acpClient,
                sessionExecutionRegistry,
                subSessionResolver,
                subSessionTurnRecorder,
                executionCheckpointService,
                chatTurnService,
                transcriptService,
                agentEventListener,
                subExecutionLifecycle,
                executionLaunchGateway,
                runtimeEventPublisher,
                new ExternalTurnLifecycle(executionCheckpointService, chatTurnService, turnViewBroadcaster, agentEventListener));

        try {
            AcpPeer peer = AcpPeer.builder()
                    .peerKey("antigravity")
                    .name("Google Antigravity")
                    .command("agy")
                    .args(List.of("acp"))
                    .build();
            submitter.submit(new ExternalAsyncDelegationSubmitter.ExternalAsyncDelegationTask(
                    100L, 1003L, "/repo", 500L, 600L, 1L, 2003L,
                    SubSessionTarget.fresh("1003"), peer, "run build", null, "/repo", null));

            assertEquals(1, ends.size());
            ArgumentCaptor<AiMessageEntity> aiCaptor = ArgumentCaptor.forClass(AiMessageEntity.class);
            ArgumentCaptor<List<ToolMessageEntity>> toolMessagesCaptor = ArgumentCaptor.forClass(List.class);
            verify(transcriptService, times(1)).appendRound(
                    eq(1003L), eq(100L), eq(3003L),
                    aiCaptor.capture(), toolMessagesCaptor.capture(), eq(ends.getFirst().getResponseId()));
            assertNull(aiCaptor.getValue().text());
            assertNull(aiCaptor.getValue().getThinking());
            assertEquals(1, aiCaptor.getValue().getToolCalls().size());
            assertEquals(1, toolMessagesCaptor.getValue().size());
            assertTrue(toolMessagesCaptor.getValue().getFirst().isError());

            verify(executionCheckpointService).save(write(2003L, 1003L, ExecutionStatusCodes.FAILED));
            verify(executionCheckpointService).clearClosurePending(2003L);
        } finally {
            submitter.close();
        }
    }

    @Test
    void doesNotEmitAiMessageWhenPromptThrowsDuringInFlightThinking() {
        AcpClient acpClient = mock(AcpClient.class);
        SessionExecutionRegistry sessionExecutionRegistry = mock(SessionExecutionRegistry.class);
        SubSessionResolver subSessionResolver = mock(SubSessionResolver.class);
        SubSessionTurnRecorder subSessionTurnRecorder = mock(SubSessionTurnRecorder.class);
        ExecutionCheckpointService executionCheckpointService = mock(ExecutionCheckpointService.class);
        ChatTurnService chatTurnService = mock(ChatTurnService.class);
        ConversationTranscriptService transcriptService = mock(ConversationTranscriptService.class);
        TurnViewBroadcaster turnViewBroadcaster = mock(TurnViewBroadcaster.class);
        AgentEventListener agentEventListener = mock(AgentEventListener.class);
        SubExecutionLifecycle subExecutionLifecycle = mock(SubExecutionLifecycle.class);
        ExecutionLaunchGateway executionLaunchGateway = mock(ExecutionLaunchGateway.class);

        when(subSessionTurnRecorder.recordExternal(anyLong(), anyLong(), any(), anyString(), any(), anyString()))
                .thenReturn(3004L);
        when(sessionExecutionRegistry.tryStartChild("2004")).thenReturn(true);

        List<AgentMessageEvent> aiMessages = new ArrayList<>();
        doAnswer(inv -> {
            aiMessages.add(inv.getArgument(0));
            return null;
        }).when(agentEventListener).onAiMessage(any());

        when(acpClient.prompt(any(), any())).thenAnswer(inv -> {
            AcpClient.PromptCommand cmd = inv.getArgument(0);
            cmd.listener().onThoughtChunk("thinking before crash");
            throw new IllegalStateException("downstream crashed");
        });

        doAnswer(inv -> {
            ExecutionLaunchSpec spec = inv.getArgument(0);
            spec.body().run();
            return null;
        }).when(executionLaunchGateway).submit(any());

        ExternalAsyncDelegationSubmitter submitter = new ExternalAsyncDelegationSubmitter(
                acpClient,
                sessionExecutionRegistry,
                subSessionResolver,
                subSessionTurnRecorder,
                executionCheckpointService,
                chatTurnService,
                transcriptService,
                agentEventListener,
                subExecutionLifecycle,
                executionLaunchGateway,
                new RuntimeEventPublisher(List.of()),
                new ExternalTurnLifecycle(executionCheckpointService, chatTurnService, turnViewBroadcaster, agentEventListener));

        try {
            AcpPeer peer = AcpPeer.builder()
                    .peerKey("antigravity")
                    .name("Google Antigravity")
                    .command("agy")
                    .args(List.of("acp"))
                    .build();
            submitter.submit(new ExternalAsyncDelegationSubmitter.ExternalAsyncDelegationTask(
                    100L, 1004L, "/repo", 500L, 600L, 1L, 2004L,
                    SubSessionTarget.fresh("1004"), peer, "run build", null, "/repo", null));

            assertTrue(aiMessages.isEmpty());
            verify(transcriptService, times(0)).appendRound(any(), any(), any(), any(), any(), any());
            verify(executionCheckpointService).save(write(2004L, 1004L, ExecutionStatusCodes.FAILED));
        } finally {
            submitter.close();
        }
    }

    /** 检查点写入的核对口径：只比对执行、会话与状态三列，时间点由生产代码取当前时刻。 */
    private static ExecutionCheckpointService.CheckpointWrite write(long executionId, long sessionId, int status) {
        return org.mockito.ArgumentMatchers.argThat((ExecutionCheckpointService.CheckpointWrite write) ->
                write != null && write.executionId() == executionId
                        && java.util.Objects.equals(write.sessionId(), sessionId)
                        && write.status() == status);
    }
}
