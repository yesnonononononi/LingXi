package com.summit.lx.session;

import com.summit.ddd.application.vo.Result;
import com.summit.lx.agent.domain.model.Agent;
import com.summit.lx.agent.domain.repository.AgentRepository;
import com.summit.lx.execution.application.service.ExecutionQueryService;
import com.summit.lx.session.application.service.SessionAggregateService;
import com.summit.lx.session.application.service.SessionMessageQueryService;
import com.summit.lx.session.application.service.TurnViewService;
import com.summit.lx.session.application.service.impl.SessionServiceImpl;
import com.summit.lx.session.domain.model.Session;
import com.summit.lx.session.domain.model.SessionExecutionBinding;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.team.application.service.TeamService;
import com.summit.lx.team.application.vo.TeamVO;
import com.summit.lx.turn.application.convert.ChatTurnConverter;
import com.summit.lx.turn.application.service.ChatTurnService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

/**
 * 会话创建与执行绑定写路径回归：{@code ensureDraft} 落库的会话元数据契约，以及
 * {@code updateExecutionBinding} 的「整笔覆盖 / 目标存在性校验」语义。
 *
 * <p>「新会话即空闲」不再以会话字段承载——会话聚合已不持有执行状态，运行态由
 * {@code ExecutionQueryService} 查询时组合（见 {@code SessionViewRunStatusTest}）。
 * 本测试只守护与状态无关的写契约：执行绑定随会话落库、可变，且锁定闸门在聚合层。</p>
 */
class SessionInitializeStatusTest {

    private static final long SESSION_ID = 100L;
    private static final long TEAM_ID = 3L;
    private static final long OTHER_TEAM_ID = 9L;
    private static final long AGENT_ID = 7L;
    /** 内置默认智能体：未指定执行体时的落点。 */
    private static final long DEFAULT_AGENT_ID = 1L;

    private final SessionAggregateService aggregate = mock(SessionAggregateService.class);
    private final TeamService teamService = mock(TeamService.class);
    private final AgentRepository agentRepository = mock(AgentRepository.class);

    @BeforeEach
    void stubDefaultAgent() {
        when(agentRepository.requireDefault()).thenReturn(
                Agent.builder().id(DEFAULT_AGENT_ID).name("默认智能体").prompt("").build());
    }

    private SessionServiceImpl service() {
        return new SessionServiceImpl(aggregate,
                mock(SessionRepository.class), mock(SessionMessageQueryService.class),
                mock(ExecutionQueryService.class), teamService, agentRepository,
                mock(ChatTurnService.class), new ChatTurnConverter(), mock(TurnViewService.class),
                mock(com.summit.lx.session.application.service.SessionExternalAgentResolver.class));
    }

    @Test
    @DisplayName("ensureDraft 首轮绑定团队：teamId 非空时随会话落库")
    void ensureDraftBindsTeamIdOnCreation() {
        when(aggregate.save(any(Session.class))).thenReturn(SESSION_ID);
        when(teamService.findById(TEAM_ID)).thenReturn(Result.success(
                TeamVO.builder().id(TEAM_ID).name("主理人团队").commanderAgentId(7L).build()));
        // 预建后返回会话视图：requireOwned 供 findById 走的那条读路径用。
        when(aggregate.requireOwned(SESSION_ID))
                .thenReturn(Session.builder().id(SESSION_ID).name("你好，帮我看看这个报错").build());

        service().ensureDraft("你好，帮我看看这个报错", null, SessionExecutionBinding.ofTeam(TEAM_ID));

        ArgumentCaptor<Session> captured = ArgumentCaptor.forClass(Session.class);
        verify(aggregate).save(captured.capture());
        assertEquals(Long.valueOf(TEAM_ID), captured.getValue().getTeamId());
        assertEquals(Long.valueOf(DEFAULT_AGENT_ID), captured.getValue().getExecutorAgentId(),
                "未指定执行体就落内置默认智能体，会话行不再有空执行体");
    }

    @Test
    @DisplayName("updateExecutionBinding：目标团队存在时把整笔覆盖交给会话聚合（落库与执行闸门都在那一层）")
    void updateExecutionBindingHandsBindingToAggregate() {
        Session session = boundSession(TEAM_ID);
        when(aggregate.requireOwned(SESSION_ID)).thenReturn(session);
        when(teamService.findById(OTHER_TEAM_ID)).thenReturn(Result.success(
                TeamVO.builder().id(OTHER_TEAM_ID).name("新团队").commanderAgentId(7L).build()));

        service().updateExecutionBinding(SESSION_ID,
                new SessionExecutionBinding(OTHER_TEAM_ID, null));

        verify(aggregate).rebindExecutionBinding(session,
                new SessionExecutionBinding(OTHER_TEAM_ID, DEFAULT_AGENT_ID));
    }

    @Test
    @DisplayName("updateExecutionBinding 传空团队：解绑回非团队会话，执行体回到内置默认智能体")
    void updateExecutionBindingWithNullTeamUnbinds() {
        Session session = boundSession(TEAM_ID);
        when(aggregate.requireOwned(SESSION_ID)).thenReturn(session);

        service().updateExecutionBinding(SESSION_ID, SessionExecutionBinding.empty());

        // 空绑定不做团队存在性校验；唯一一次 findById 来自收尾的视图装配（会话仍挂在 TEAM_ID 上）。
        verify(teamService, times(1)).findById(TEAM_ID);
        verify(aggregate).rebindExecutionBinding(session,
                new SessionExecutionBinding(null, DEFAULT_AGENT_ID));
    }

    @Test
    @DisplayName("updateExecutionBinding 目标团队不存在：拒绝，不落库")
    void updateExecutionBindingRejectsUnknownTeam() {
        Session session = boundSession(TEAM_ID);
        when(aggregate.requireOwned(SESSION_ID)).thenReturn(session);
        when(teamService.findById(OTHER_TEAM_ID)).thenReturn(Result.success(null));

        assertThrows(ClientException.class, () -> service().updateExecutionBinding(SESSION_ID,
                SessionExecutionBinding.ofTeam(OTHER_TEAM_ID)));

        verify(aggregate, never()).rebindExecutionBinding(any(Session.class), any());
    }

    @Test
    @DisplayName("updateExecutionBinding 目标 Agent 已被删除：拒绝，不把死引用写进会话")
    void updateExecutionBindingRejectsDeletedAgent() {
        Session session = boundSession(null);
        when(aggregate.requireOwned(SESSION_ID)).thenReturn(session);
        when(agentRepository.findById(AGENT_ID)).thenReturn(Optional.empty());

        assertThrows(ClientException.class, () -> service().updateExecutionBinding(SESSION_ID,
                new SessionExecutionBinding(null, AGENT_ID)));

        verify(aggregate, never()).rebindExecutionBinding(any(Session.class), any());
    }

    @Test
    @DisplayName("目标 Agent 存在：执行体随绑定落库")
    void updateExecutionBindingWritesExecutorAgent() {
        Session session = boundSession(null);
        when(aggregate.requireOwned(SESSION_ID)).thenReturn(session);
        when(agentRepository.findById(AGENT_ID)).thenReturn(Optional.of(
                Agent.builder().id(AGENT_ID).name("工程师").prompt("p").build()));

        service().updateExecutionBinding(SESSION_ID, new SessionExecutionBinding(null, AGENT_ID));

        verify(aggregate).rebindExecutionBinding(session, new SessionExecutionBinding(null, AGENT_ID));
    }

    private static Session boundSession(Long teamId) {
        return Session.builder().id(SESSION_ID).rootSessionId(Session.ROOT_SESSION_ID)
                .name("团队会话").teamId(teamId).build();
    }
}
