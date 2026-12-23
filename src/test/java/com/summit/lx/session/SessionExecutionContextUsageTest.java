package com.summit.lx.session;

import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.AgentRuntimeParameters;
import com.summit.core.agent.Execution;
import com.summit.core.compact.ContextUsageMetric;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.session.application.port.SessionExecutionGuard;
import com.summit.lx.session.application.service.SessionAggregateService;
import com.summit.lx.session.application.service.SessionNodeDeletion;
import com.summit.lx.session.domain.model.Session;
import com.summit.lx.session.domain.repo.MessageRepository;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.turn.domain.repo.ChatTurnRepository;
import com.summit.lx.workflow.application.projection.SessionContextUsageProjector;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

/** 用量缺失不能覆盖历史快照，子会话用量必须写入自身会话。 */
class SessionExecutionContextUsageTest {
    private final SessionRepository repository = mock(SessionRepository.class);
    private final SessionAggregateService service = new SessionAggregateService(repository,
            mock(MessageRepository.class), mock(ChatTurnRepository.class),
            mock(SessionExecutionGuard.class), mock(SessionNodeDeletion.class), mock(ApplicationEventPublisher.class));

    private final SessionContextUsageProjector projector = new SessionContextUsageProjector(service);

    @Test
    void storesMetricInExecutionSessionInsteadOfRootSession() {
        Session session = Session.builder().id(200L).rootSessionId(100L).build();
        when(repository.findById(200L)).thenReturn(Optional.of(session));
        Execution execution = execution(Map.of(ExecutionAttributes.SESSION_ID, "200"),
                new ContextUsageMetric(300, 1000, 0.3));

        projector.saveExecutionContextUsage(execution);

        assertEquals(300L, session.getContextTokenCount());
        assertEquals(1000, session.getContextMaxTokens());
        assertEquals(0.3, session.getContextRatio());
        verify(repository).findById(200L);
        verify(repository).updateById(session);
        verifyNoMoreInteractions(repository);
    }

    @Test
    void missingMetricOrSessionDoesNotWriteFabricatedUsage() {
        projector.saveExecutionContextUsage(null);
        projector.saveExecutionContextUsage(execution(Map.of(ExecutionAttributes.SESSION_ID, "200"), null));
        projector.saveExecutionContextUsage(execution(Map.of(), new ContextUsageMetric(300, 1000, 0.3)));
        verifyNoInteractions(repository);
    }

    private static Execution execution(Map<String, Object> attributes, ContextUsageMetric metric) {
        AgentRequest request = AgentRequest.builder().runtimeParameters(
                AgentRuntimeParameters.builder().attributes(attributes).build()).build();
        return Execution.builder().id("9001").agentRequest(request).contextUsageMetric(metric).build();
    }
}
