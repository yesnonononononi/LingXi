package com.summit.dp.session;

import com.summit.dp.session.application.port.SessionExecutionGuard;
import com.summit.dp.session.application.service.SessionAggregateService;
import com.summit.dp.session.application.service.SessionNodeDeletion;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.repo.MessageRepository;
import com.summit.dp.session.domain.repo.SessionRepository;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.turn.domain.repo.ChatTurnRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * 换绑协作团队的执行闸门：运行中换绑会让「本轮按旧队跑、恢复后按新队跑」。
 *
 * <p>判据本身（{@code CREATED}/{@code RUNNING} 拦、{@code SUSPENDED} 放行）由
 * {@code RunningExecutionGuardTest} 守着，这里只守护「换绑是否真的问了闸门、
 * 被拒时有没有把绑定改掉」——那正是注释承诺过、实现曾经漏掉的那一步。</p>
 */
class SessionTeamRebindGuardTest {

    private static final long SESSION_ID = 100L;
    private static final long TEAM_ID = 3L;
    private static final long OTHER_TEAM_ID = 9L;

    private final SessionRepository sessions = mock(SessionRepository.class);
    private final SessionExecutionGuard guard = mock(SessionExecutionGuard.class);
    private final SessionAggregateService aggregate = new SessionAggregateService(
            sessions, mock(MessageRepository.class), mock(ChatTurnRepository.class), guard,
            mock(SessionNodeDeletion.class), mock(ApplicationEventPublisher.class));

    @Test
    @DisplayName("执行中换绑：拒绝并保持原绑定（闸门在改字段之前）")
    void rejectsRebindWhileAnExecutionIsRunning() {
        Session session = boundSession(TEAM_ID);
        doThrow(new ClientException("会话正在执行中，请等本轮结束后再切换团队"))
                .when(guard).requireNoRunningExecution(eq(List.of(SESSION_ID)), anyString());

        assertThrows(ClientException.class, () -> aggregate.rebindTeam(session, OTHER_TEAM_ID));

        assertEquals(Long.valueOf(TEAM_ID), session.getTeamId(), "被拒时不得改动原绑定");
        verify(sessions, never()).updateById(any());
    }

    @Test
    @DisplayName("闸门放行：换绑写入并落库（挂起态由判据放行，service 侧只接线）")
    void writesBindingWhenTheGuardAllows() {
        Session session = boundSession(TEAM_ID);

        aggregate.rebindTeam(session, OTHER_TEAM_ID);

        verify(guard).requireNoRunningExecution(eq(List.of(SESSION_ID)), anyString());
        assertEquals(Long.valueOf(OTHER_TEAM_ID), session.getTeamId());
        verify(sessions).updateById(session);
    }

    @Test
    @DisplayName("重复选中同一个团队：幂等返回，不惊动闸门")
    void sameTeamIsIdempotent() {
        Session session = boundSession(TEAM_ID);

        aggregate.rebindTeam(session, TEAM_ID);

        verifyNoInteractions(guard);
        verify(sessions, never()).updateById(any());
    }

    private static Session boundSession(Long teamId) {
        return Session.builder().id(SESSION_ID).rootSessionId(Session.ROOT_SESSION_ID)
                .name("团队会话").teamId(teamId).build();
    }
}
