package com.summit.lx.session;

import com.summit.lx.session.application.port.SessionExecutionGuard;
import com.summit.lx.session.application.service.SessionAggregateService;
import com.summit.lx.session.application.service.SessionNodeDeletion;
import com.summit.lx.session.domain.model.Session;
import com.summit.lx.session.domain.repo.MessageRepository;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.turn.domain.repo.ChatTurnRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 历史代际持有者的解析口径：普通会话取自身，子会话归所属根会话；
 * 根 id 在会话表里查不到会话行时退回子会话自身，否则历史分页会按「会话不存在」报 403。
 */
class SessionHistoryRevisionOwnerTest {

    private static final long ROOT_ID = 8101L;
    private static final long MISSING_ROOT_ID = 8201L;
    private static final long SUB_ID = 8301L;

    private final SessionRepository sessionRepository = mock(SessionRepository.class);
    private final SessionAggregateService service = new SessionAggregateService(
            sessionRepository,
            mock(MessageRepository.class),
            mock(ChatTurnRepository.class),
            mock(SessionExecutionGuard.class),
            mock(SessionNodeDeletion.class),
            mock(ApplicationEventPublisher.class));

    @Test
    @DisplayName("根会话自身即历史代际持有者，不额外查会话表")
    void rootSessionOwnsItsRevision() {
        Session root = Session.builder().id(ROOT_ID).rootSessionId(Session.ROOT_SESSION_ID).build();

        assertSame(root, service.historyRevisionOwner(root), "根会话应原样返回");

        verifyNoInteractions(sessionRepository);
    }

    @Test
    @DisplayName("子会话的历史代际归所属根会话")
    void subSessionDelegatesToRoot() {
        Session root = Session.builder().id(ROOT_ID).rootSessionId(Session.ROOT_SESSION_ID).build();
        when(sessionRepository.findById(ROOT_ID)).thenReturn(Optional.of(root));
        Session sub = Session.builder().id(SUB_ID).rootSessionId(ROOT_ID).build();

        assertSame(root, service.historyRevisionOwner(sub));
    }

    @Test
    @DisplayName("子会话的根不是会话行时退回自身")
    void subSessionWithoutRootRowFallsBackToSelf() {
        when(sessionRepository.findById(MISSING_ROOT_ID)).thenReturn(Optional.empty());
        Session sub = Session.builder().id(SUB_ID).rootSessionId(MISSING_ROOT_ID).build();

        assertSame(sub, service.historyRevisionOwner(sub));
    }
}
