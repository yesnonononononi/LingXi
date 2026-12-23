package com.summit.lx.workflow.infrastructure.loop;

import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.AgentRuntimeParameters;
import com.summit.core.agent.Execution;
import com.summit.core.compact.CompactInput;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.session.domain.model.Session;
import com.summit.lx.session.domain.model.SessionSource;
import com.summit.lx.session.domain.repo.SessionRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 侧栏会话的压缩输入：只加分区规则，不动历史；主会话与无归属执行原样返回。
 */
class SideChatCompactInputCustomizerTest {

    private static final long SIDE_SESSION = 11L;

    private final SessionRepository sessions = mock(SessionRepository.class);
    private final SideChatCompactInputCustomizer customizer = new SideChatCompactInputCustomizer(sessions);

    private static Execution execution(Long sessionId) {
        Map<String, Object> attributes = sessionId == null
                ? Map.of()
                : Map.of(ExecutionAttributes.SESSION_ID, String.valueOf(sessionId));
        AgentRequest request = AgentRequest.builder()
                .executionId("9001")
                .runtimeParameters(AgentRuntimeParameters.builder().attributes(attributes).build())
                .build();
        return Execution.builder().id("9001").agentRequest(request).build();
    }

    private static CompactInput input() {
        return CompactInput.of(List.of(
                UserMessageEntity.from("继承来的历史"),
                UserMessageEntity.from("本会话的问题")));
    }

    private static Session session(long id, SessionSource source) {
        return Session.builder().id(id).name("会话").rootSessionId(Session.ROOT_SESSION_ID)
                .source(source).build();
    }

    @Test
    void sideChatCompactionReceivesThePartitionRules() {
        when(sessions.findById(SIDE_SESSION)).thenReturn(Optional.of(session(SIDE_SESSION, SessionSource.SIDE)));
        CompactInput source = input();

        CompactInput customized = customizer.customize(execution(SIDE_SESSION), source);

        assertEquals(SideChatCompactInputCustomizer.RULES, customized.instructions());
        assertSame(source.messages(), customized.messages(), "规则只追加到系统提示，历史本身不动");
    }

    @Test
    void mainSessionAndExecutionWithoutSessionAreLeftUntouched() {
        when(sessions.findById(21L)).thenReturn(Optional.of(session(21L, SessionSource.USER)));
        CompactInput main = input();
        assertSame(main, customizer.customize(execution(21L), main));

        when(sessions.findById(31L)).thenReturn(Optional.empty());
        CompactInput deleted = input();
        assertSame(deleted, customizer.customize(execution(31L), deleted));

        CompactInput orphan = input();
        assertSame(orphan, customizer.customize(execution(null), orphan));
    }

    @Test
    void rulesAnchorOnTheScopeNoteOpening() {
        assertTrue(SideChatScopeInterceptor.SCOPE_NOTE.startsWith(SideChatScopeInterceptor.NOTE_OPENING),
                "首句是压缩链路的边界锚点，身份说明必须以它开头");
        assertTrue(SideChatCompactInputCustomizer.RULES.contains(SideChatScopeInterceptor.NOTE_OPENING),
                "规则引用的锚点必须与身份说明首句一致，否则摘要模型认不出边界");
    }
}
