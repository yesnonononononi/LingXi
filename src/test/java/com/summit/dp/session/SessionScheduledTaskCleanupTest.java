package com.summit.dp.session;

import com.summit.dp.agent.domain.repository.AgentRepository;
import com.summit.dp.execution.application.service.ExecutionQueryService;
import com.summit.dp.session.application.service.SessionAggregateService;
import com.summit.dp.session.application.service.SessionMessageQueryService;
import com.summit.dp.session.application.service.TurnViewService;
import com.summit.dp.session.application.service.impl.SessionServiceImpl;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.model.SessionSource;
import com.summit.dp.session.domain.repo.SessionRepository;
import com.summit.dp.team.application.service.TeamService;
import com.summit.dp.turn.application.convert.ChatTurnConverter;
import com.summit.dp.turn.application.service.ChatTurnService;
import com.summit.dp.workspace.application.service.WorkspaceService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.mockito.Mockito.*;

/**
 * 定时任务删除时的审计会话清理：一个任务可能派生多条根会话，每条都要走会话删除主链路。
 */
class SessionScheduledTaskCleanupTest {

    private final SessionAggregateService aggregate = mock(SessionAggregateService.class);
    private final SessionRepository repository = mock(SessionRepository.class);
    private final SessionServiceImpl service = new SessionServiceImpl(aggregate,
            mock(WorkspaceService.class),
            repository,
            mock(SessionMessageQueryService.class),
            mock(ExecutionQueryService.class),
            mock(TeamService.class),
            mock(AgentRepository.class),
            mock(ChatTurnService.class),
            mock(ChatTurnConverter.class),
            mock(TurnViewService.class));

    @Test
    @DisplayName("按任务删除审计会话：该任务下的每条根会话都要删")
    void deleteByScheduledTaskRemovesEveryDerivedRootSession() {
        when(repository.findByScheduledTaskId(9L)).thenReturn(List.of(session(901L), session(902L)));

        service.deleteByScheduledTask(9L);

        verify(aggregate).deleteById(901L);
        verify(aggregate).deleteById(902L);
    }

    @Test
    @DisplayName("任务没有派生过会话：一次删除都不发")
    void deleteByScheduledTaskWithoutSessionsTouchesNothing() {
        when(repository.findByScheduledTaskId(10L)).thenReturn(List.of());

        service.deleteByScheduledTask(10L);

        verifyNoInteractions(aggregate);
    }

    private static Session session(long id) {
        return Session.builder()
                .id(id)
                .name("审计会话")
                .source(SessionSource.SCHEDULED)
                .scheduledTaskId(9L)
                .build();
    }
}
