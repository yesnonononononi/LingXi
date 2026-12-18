package com.summit.dp.session;

import com.summit.dp.session.application.port.SessionExecutionGuard;
import com.summit.dp.session.application.service.SessionAggregateService;
import com.summit.dp.session.application.service.SessionNodeDeletion;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.model.SessionExecutionBinding;
import com.summit.dp.session.domain.repo.MessageRepository;
import com.summit.dp.session.domain.repo.SessionRepository;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.turn.domain.repo.ChatTurnRepository;
import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * 换绑执行绑定的执行闸门：一次完整执行生命周期内不允许改团队 / 单 Agent / 权限档位。
 *
 * <p>判据本身（{@code CREATED}/{@code RUNNING}/{@code SUSPENDED} 全拦、终态放行）由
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
    @DisplayName("本轮执行未结束（含挂起）时换绑：拒绝并保持原绑定（闸门在改字段之前）")
    void rejectsRebindWhileAnExecutionIsRunning() {
        Session session = boundSession(TEAM_ID);
        doThrow(new ClientException("本轮执行尚未结束（挂起待审批也算），请先结束这一轮再更改执行设置"))
                .when(guard).requireNoUnfinishedExecution(eq(List.of(SESSION_ID)), anyString());

        assertThrows(ClientException.class,
                () -> aggregate.rebindExecutionBinding(session, SessionExecutionBinding.ofTeam(OTHER_TEAM_ID)));

        assertEquals(Long.valueOf(TEAM_ID), session.getTeamId(), "被拒时不得改动原绑定");
        verify(sessions, never()).updateById(any());
    }

    @Test
    @DisplayName("闸门放行：换绑写入并落库（挂起由判据拦，这里只验接线）")
    void writesBindingWhenTheGuardAllows() {
        Session session = boundSession(TEAM_ID);

        aggregate.rebindExecutionBinding(session,
                new SessionExecutionBinding(OTHER_TEAM_ID, null, AgentPermissionMode.DELEGATED_APPROVAL));

        verify(guard).requireNoUnfinishedExecution(eq(List.of(SESSION_ID)), anyString());
        assertEquals(Long.valueOf(OTHER_TEAM_ID), session.getTeamId());
        assertEquals(AgentPermissionMode.DELEGATED_APPROVAL, session.getPermissionMode());
        verify(sessions).updateById(session);
    }

    @Test
    @DisplayName("重复选中同一个团队：幂等返回，不惊动闸门")
    void sameTeamIsIdempotent() {
        Session session = boundSession(TEAM_ID);

        aggregate.rebindExecutionBinding(session, SessionExecutionBinding.ofTeam(TEAM_ID));

        verifyNoInteractions(guard);
        verify(sessions, never()).updateById(any());
    }

    private static Session boundSession(Long teamId) {
        return Session.builder().id(SESSION_ID).rootSessionId(Session.ROOT_SESSION_ID)
                .name("团队会话").teamId(teamId).build();
    }
}
