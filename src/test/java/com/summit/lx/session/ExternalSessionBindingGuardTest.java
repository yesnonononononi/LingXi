package com.summit.lx.session;

import com.summit.ddd.application.vo.Result;
import com.summit.lx.agent.domain.model.Agent;
import com.summit.lx.agent.domain.model.AgentKind;
import com.summit.lx.agent.domain.repository.AgentRepository;
import com.summit.lx.execution.application.service.ExecutionQueryService;
import com.summit.lx.session.application.service.SessionAggregateService;
import com.summit.lx.session.application.service.SessionExternalAgentResolver;
import com.summit.lx.session.application.service.SessionMessageQueryService;
import com.summit.lx.session.application.service.TurnViewService;
import com.summit.lx.session.application.service.impl.SessionServiceImpl;
import com.summit.lx.session.domain.model.Session;
import com.summit.lx.session.domain.model.SessionExecutionBinding;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.team.application.service.TeamService;
import com.summit.lx.turn.application.convert.ChatTurnConverter;
import com.summit.lx.turn.application.service.ChatTurnService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * 外部 ACP 会话草稿复用与正式会话换绑锁定边界验证。
 */
class ExternalSessionBindingGuardTest {

    private static final long LOCAL_AGENT_ID = 1L;
    private static final long EXTERNAL_AGENT_ID = 2L;
    private static final long OTHER_LOCAL_AGENT_ID = 3L;

    private SessionAggregateService aggregate;
    private SessionRepository sessionRepository;
    private AgentRepository agentRepository;
    private SessionServiceImpl service;

    @BeforeEach
    void setUp() {
        aggregate = mock(SessionAggregateService.class);
        sessionRepository = mock(SessionRepository.class);
        agentRepository = mock(AgentRepository.class);
        ExecutionQueryService executionQueryService = mock(ExecutionQueryService.class);
        when(executionQueryService.latestStatesBySession(any())).thenReturn(Map.of());

        Agent localAgent = Agent.builder().id(LOCAL_AGENT_ID).name("默认智能体")
                .kind(AgentKind.SYSTEM).builtinKey("default").build();
        Agent externalAgent = Agent.builder().id(EXTERNAL_AGENT_ID).name("Codex")
                .kind(AgentKind.EXTERNAL).externalPeerKey("codex").build();
        Agent otherLocalAgent = Agent.builder().id(OTHER_LOCAL_AGENT_ID).name("另一个本地智能体")
                .kind(AgentKind.SYSTEM).builtinKey("other").build();
        when(agentRepository.requireDefault()).thenReturn(localAgent);
        when(agentRepository.findById(LOCAL_AGENT_ID)).thenReturn(Optional.of(localAgent));
        when(agentRepository.findById(EXTERNAL_AGENT_ID)).thenReturn(Optional.of(externalAgent));
        when(agentRepository.findById(OTHER_LOCAL_AGENT_ID)).thenReturn(Optional.of(otherLocalAgent));
        when(agentRepository.findList(any())).thenReturn(List.of(localAgent, externalAgent, otherLocalAgent));

        TeamService teamService = mock(TeamService.class);
        service = new SessionServiceImpl(
                aggregate, sessionRepository, mock(SessionMessageQueryService.class),
                executionQueryService, teamService, agentRepository,
                mock(ChatTurnService.class), mock(ChatTurnConverter.class), mock(TurnViewService.class),
                new SessionExternalAgentResolver(agentRepository, teamService, null));
    }

    @Test
    void ensureDraftKeepsExistingDraftBindingWhenCallerDoesNotSpecifyBinding() {
        Session existingDraft = Session.builder().id(10L).name("新会话").draftKey("cwd:none")
                .executorAgentId(EXTERNAL_AGENT_ID).build();
        when(sessionRepository.findIdByDraftKey("cwd:none")).thenReturn(Optional.of(10L));
        when(aggregate.requireOwned(10L)).thenReturn(existingDraft);

        service.ensureDraft("", null, SessionExecutionBinding.empty());

        verify(aggregate, never()).rebindExecutionBinding(any(), any());
    }

    @Test
    void ensureDraftRebindsExistingDraftWhenCallerExplicitlySpecifiesExternalAgent() {
        Session existingDraft = Session.builder().id(10L).name("新会话").draftKey("cwd:none")
                .executorAgentId(LOCAL_AGENT_ID).build();
        when(sessionRepository.findIdByDraftKey("cwd:none")).thenReturn(Optional.of(10L));
        when(aggregate.requireOwned(10L)).thenReturn(existingDraft);

        service.ensureDraft("", null, new SessionExecutionBinding(null, EXTERNAL_AGENT_ID));

        verify(aggregate).rebindExecutionBinding(eq(existingDraft),
                eq(new SessionExecutionBinding(null, EXTERNAL_AGENT_ID)));
    }

    @Test
    void draftSessionAllowsSwitchingBetweenLocalAndExternalAgent() {
        Session draft = Session.builder().id(11L).name("新会话").draftKey("cwd:none")
                .executorAgentId(LOCAL_AGENT_ID).build();
        when(aggregate.requireOwned(11L)).thenReturn(draft);

        service.updateExecutionBinding(11L, new SessionExecutionBinding(null, EXTERNAL_AGENT_ID));

        verify(aggregate).rebindExecutionBinding(eq(draft),
                eq(new SessionExecutionBinding(null, EXTERNAL_AGENT_ID)));
    }

    @Test
    void promotedSessionRejectsSwitchingInvolvingExternalAgent() {
        Session promotedExternal = Session.builder().id(12L).name("已开聊外部会话").draftKey(null)
                .executorAgentId(EXTERNAL_AGENT_ID).build();
        when(aggregate.requireOwned(12L)).thenReturn(promotedExternal);

        assertThrows(ClientException.class, () ->
                service.updateExecutionBinding(12L, new SessionExecutionBinding(null, LOCAL_AGENT_ID)));
        verify(aggregate, never()).rebindExecutionBinding(any(), any());

        Session promotedLocal = Session.builder().id(13L).name("已开聊本地会话").draftKey(null)
                .executorAgentId(LOCAL_AGENT_ID).build();
        when(aggregate.requireOwned(13L)).thenReturn(promotedLocal);

        assertThrows(ClientException.class, () ->
                service.updateExecutionBinding(13L, new SessionExecutionBinding(null, EXTERNAL_AGENT_ID)));
        verify(aggregate, never()).rebindExecutionBinding(any(), any());
    }

    @Test
    void promotedExternalSessionAllowsUnchangedBinding() {
        Session promotedExternal = Session.builder().id(15L).name("已开聊外部会话").draftKey(null)
                .executorAgentId(EXTERNAL_AGENT_ID).build();
        when(aggregate.requireOwned(15L)).thenReturn(promotedExternal);

        service.updateExecutionBinding(15L, new SessionExecutionBinding(null, EXTERNAL_AGENT_ID));

        verify(aggregate).rebindExecutionBinding(eq(promotedExternal),
                eq(new SessionExecutionBinding(null, EXTERNAL_AGENT_ID)));
    }

    @Test
    void promotedLocalSessionStillAllowsSwitchingBetweenLocalAgents() {
        Session promotedLocal = Session.builder().id(14L).name("已开聊本地会话").draftKey(null)
                .executorAgentId(LOCAL_AGENT_ID).build();
        when(aggregate.requireOwned(14L)).thenReturn(promotedLocal);

        service.updateExecutionBinding(14L, new SessionExecutionBinding(null, OTHER_LOCAL_AGENT_ID));

        verify(aggregate).rebindExecutionBinding(eq(promotedLocal),
                eq(new SessionExecutionBinding(null, OTHER_LOCAL_AGENT_ID)));
    }

    @Test
    void sessionViewExposesExternalPeerKeyOnlyForExternalSessions() {
        Session externalSession = Session.builder().id(20L).name("外部会话")
                .executorAgentId(EXTERNAL_AGENT_ID).build();
        when(aggregate.requireOwned(20L)).thenReturn(externalSession);

        var externalVo = service.findById(20L).getData();
        org.junit.jupiter.api.Assertions.assertEquals("codex", externalVo.getExternalPeerKey());

        Session localSession = Session.builder().id(21L).name("本地会话")
                .executorAgentId(LOCAL_AGENT_ID).build();
        when(aggregate.requireOwned(21L)).thenReturn(localSession);

        var localVo = service.findById(21L).getData();
        org.junit.jupiter.api.Assertions.assertNull(localVo.getExternalPeerKey());
    }
}
