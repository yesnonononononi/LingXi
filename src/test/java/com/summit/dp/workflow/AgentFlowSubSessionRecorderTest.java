package com.summit.dp.workflow;

import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.AgentRuntimeParameters;
import com.summit.core.agent.ContextSpec;
import com.summit.core.conf.SensitiveDataSpec;
import com.summit.core.conf.TextModelConfig;
import com.summit.dp.agent.application.vo.AgentVO;
import com.summit.dp.agentflow.application.vo.WorkflowRunVO;
import com.summit.dp.execution.ExecutionEventMetadata;
import com.summit.dp.execution.application.service.RuntimeConfigurationService;
import com.summit.dp.session.application.service.ConversationTranscriptService;
import com.summit.dp.session.application.service.ModelContextService;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.model.SessionSource;
import com.summit.dp.session.domain.repo.SessionRepository;
import com.summit.dp.turn.application.service.ChatTurnService;
import com.summit.dp.turn.domain.model.ChatTurnStatus;
import com.summit.dp.workflow.application.chat.SubSessionTurnRecorder;
import com.summit.dp.workflow.infrastructure.agentflow.AgentFlowSubSessionRecorder;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 工作流节点子会话落账验证：建立子轮次、写入事件元数据、写消息失败时收口孤立轮次。
 */
class AgentFlowSubSessionRecorderTest {

    @Test
    @DisplayName("建立子轮次、注入归属元数据并追加用户任务消息")
    void recordsTurnMetadataAndUserMessage() {
        ChatTurnService chatTurnService = mock(ChatTurnService.class);
        ConversationTranscriptService transcriptService = mock(ConversationTranscriptService.class);
        RuntimeConfigurationService runtimeConfigurations = mock(RuntimeConfigurationService.class);
        SessionRepository sessionRepository = mock(SessionRepository.class);

        Session root = Session.builder().id(700L).rootSessionId(Session.ROOT_SESSION_ID).historyRevision(3L).build();
        when(sessionRepository.findById(700L)).thenReturn(Optional.of(root));
        TextModelConfig model = TextModelConfig.builder()
                .modelName("deepseek-chat")
                .build();
        when(runtimeConfigurations.resolveModel(55L, 2)).thenReturn(model);
        when(chatTurnService.acceptTurn(eq(9001L), eq(700L), eq(800L), eq(6001L), any())).thenReturn(7001L);

        AgentFlowSubSessionRecorder recorder = new AgentFlowSubSessionRecorder(
                new SubSessionTurnRecorder(chatTurnService, transcriptService, runtimeConfigurations),
                sessionRepository, mock(ModelContextService.class));

        AgentRequest request = AgentRequest.builder()
                .executionId("6001")
                .contextSpec(ContextSpec.builder().context(List.of()).build())
                .modelConfigSpec(SensitiveDataSpec.builder().id(55L).version(2).build())
                .runtimeParameters(AgentRuntimeParameters.builder().attributes(Map.of()).build())
                .build();
        AgentVO agent = new AgentVO();
        agent.setId(76L);
        agent.setName("CodebaseExplorer");

        recorder.record(runView(700L, 800L), request, 9001L, agent, "完成第一步");

        Map<String, Object> metadata = request.getRuntimeParameters().getEventMetaData();
        assertEquals("700", metadata.get(ExecutionEventMetadata.ROOT_SESSION_ID));
        assertEquals("9001", metadata.get(ExecutionEventMetadata.SESSION_ID));
        assertEquals("7001", metadata.get(ExecutionEventMetadata.TURN_ID));
        assertEquals("800", metadata.get(ExecutionEventMetadata.PARENT_TURN_ID));
        assertEquals("3", metadata.get(ExecutionEventMetadata.HISTORY_REVISION));
        assertEquals("76", metadata.get(ExecutionEventMetadata.AGENT_ID));
        assertEquals("CodebaseExplorer", metadata.get(ExecutionEventMetadata.AGENT_NAME));
        assertEquals(SessionSource.WORKFLOW_NODE.name(), metadata.get(ExecutionEventMetadata.SESSION_SOURCE));

        verify(transcriptService).appendUser(eq(9001L), eq(700L), eq(7001L),
                argThat(msg -> "完成第一步".equals(msg.text())));
    }

    @Test
    @DisplayName("追加用户消息失败时收口刚建立的子轮次，避免留下孤立 ACCEPTED 行")
    void marksTurnFailedWhenTranscriptAppendThrows() {
        ChatTurnService chatTurnService = mock(ChatTurnService.class);
        ConversationTranscriptService transcriptService = mock(ConversationTranscriptService.class);
        RuntimeConfigurationService runtimeConfigurations = mock(RuntimeConfigurationService.class);
        SessionRepository sessionRepository = mock(SessionRepository.class);

        when(sessionRepository.findById(700L)).thenReturn(Optional.empty());
        when(chatTurnService.acceptTurn(eq(9002L), eq(700L), isNull(), eq(6002L), any())).thenReturn(7002L);
        doThrow(new IllegalStateException("落盘失败")).when(transcriptService)
                .appendUser(eq(9002L), eq(700L), eq(7002L), any());

        AgentFlowSubSessionRecorder recorder = new AgentFlowSubSessionRecorder(
                new SubSessionTurnRecorder(chatTurnService, transcriptService, runtimeConfigurations),
                sessionRepository, mock(ModelContextService.class));

        AgentRequest request = AgentRequest.builder()
                .executionId("6002")
                .contextSpec(ContextSpec.builder().context(List.of()).build())
                .build();

        assertThrows(IllegalStateException.class,
                () -> recorder.record(runView(700L, null), request, 9002L, null, "任务正文"));

        verify(chatTurnService).markTerminal(eq("6002"), eq(ChatTurnStatus.FAILED),
                isNull(), isNull(), isNull(), any(), eq(700L));
    }

    private static WorkflowRunVO runView(long sessionId, Long turnId) {
        return new WorkflowRunVO(1L, 2L, "E2E 闭环验证", 1, sessionId, turnId, 10L, 10L, "RUNNING",
                0L, 0L, null, 1, null, null, null, null);
    }
}
