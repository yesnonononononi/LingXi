package com.summit.dp.workflow.infrastructure.loop;

import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.AgentRuntimeParameters;
import com.summit.core.agent.Execution;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.core.conversation.message.Message;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.core.runtime.loop.InterceptorResult;
import com.summit.core.runtime.loop.LoopContext;
import com.summit.core.runtime.loop.LoopMessages;
import com.summit.dp.execution.ExecutionAttributes;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.model.SessionSource;
import com.summit.dp.session.domain.repo.SessionRepository;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 侧栏身份说明：只在侧栏会话注入一次，压缩重建后能补回，主会话不受影响。
 */
class SideChatScopeInterceptorTest {

    private static final long SIDE_SESSION = 11L;

    private final SessionRepository sessions = mock(SessionRepository.class);
    private final SideChatScopeInterceptor interceptor = new SideChatScopeInterceptor(sessions);

    private static Execution execution(Long sessionId, List<Message> messages) {
        Map<String, Object> attributes = sessionId == null
                ? Map.of()
                : Map.of(ExecutionAttributes.SESSION_ID, String.valueOf(sessionId));
        AgentRequest request = AgentRequest.builder()
                .executionId("9001")
                .runtimeParameters(AgentRuntimeParameters.builder().attributes(attributes).build())
                .build();
        return Execution.builder().id("9001").agentRequest(request)
                .messages(new ArrayList<>(messages)).build();
    }

    private static LoopContext context(Execution execution) {
        return LoopContext.withCompactionCounter(
                LoopMessages.builder().execution(execution).build(), null, () -> 0, null,
                added -> added.forEach(message -> execution.getMessages().add(message)));
    }

    private static Session session(long id, SessionSource source) {
        return Session.builder().id(id).name("会话").rootSessionId(Session.ROOT_SESSION_ID)
                .source(source).build();
    }

    @Test
    void sideChatGetsTheScopeNoteAsASyntheticUserMessage() {
        when(sessions.findById(SIDE_SESSION)).thenReturn(Optional.of(session(SIDE_SESSION, SessionSource.SIDE)));
        Execution execution = execution(SIDE_SESSION, List.of(AiMessageEntity.builder().text("继承来的历史").build()));

        assertSame(InterceptorResult.NONE, interceptor.onBeforeModelInvoke(context(execution)));

        List<Message> messages = execution.getMessages();
        assertEquals(2, messages.size());
        UserMessageEntity note = assertInstanceOf(UserMessageEntity.class, messages.getLast());
        assertTrue(note.hasCompactionMarker(), "必须是合成用户消息，否则会被当成真实用户发言");
        assertTrue(note.text().contains("侧栏聊天"), note.text());
        // 判据锚在「授权口径」上：说明必须点明动工作区要先拿到授权，而不是把面板写成只读。
        assertTrue(note.text().contains("授权"), note.text());
    }

    @Test
    void injectedNoteIsNotRepeatedAndCostsNoQueryInLaterRounds() {
        Execution execution = execution(SIDE_SESSION, List.of(
                UserMessageEntity.from("旧说明 " + SideChatScopeInterceptor.SCOPE_NOTE).markPendingCompaction()));

        assertSame(InterceptorResult.NONE, interceptor.onBeforeModelInvoke(context(execution)));

        assertEquals(1, execution.getMessages().size());
        verifyNoInteractions(sessions);
    }

    @Test
    void mainSessionIsNeverInjected() {
        when(sessions.findById(21L)).thenReturn(Optional.of(session(21L, SessionSource.USER)));
        Execution execution = execution(21L, List.of(AiMessageEntity.builder().text("普通主会话").build()));

        interceptor.onBeforeModelInvoke(context(execution));

        assertEquals(1, execution.getMessages().size());
        verify(sessions).findById(21L);
    }

    @Test
    void missingSessionOrMissingSessionIdIsSkippedWithoutFailing() {
        Execution withoutSessionId = execution(null, List.of(AiMessageEntity.builder().text("无归属").build()));
        interceptor.onBeforeModelInvoke(context(withoutSessionId));
        assertEquals(1, withoutSessionId.getMessages().size());

        when(sessions.findById(31L)).thenReturn(Optional.empty());
        Execution missing = execution(31L, List.of(AiMessageEntity.builder().text("会话已删").build()));
        interceptor.onBeforeModelInvoke(context(missing));
        assertEquals(1, missing.getMessages().size());
    }
}
