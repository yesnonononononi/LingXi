package com.summit.dp.workflow.infrastructure.loop;

import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.AgentRuntimeParameters;
import com.summit.core.agent.Execution;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.core.conversation.message.Message;
import com.summit.core.runtime.loop.InterceptorResult;
import com.summit.core.runtime.loop.LoopContext;
import com.summit.core.runtime.loop.LoopMessages;
import com.summit.dp.execution.ExecutionAttributes;
import com.summit.dp.session.application.service.ActiveLoopContextRegistry;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * 轮末发布：轮次号取执行自身的轮次计数，会话标识取执行携带的属性；收尾只撤销自己那份。
 */
class ActiveLoopContextPublisherTest {

    private static final long SESSION = 11L;
    private static final String EXECUTION = "9001";

    private final ActiveLoopContextRegistry contexts = mock(ActiveLoopContextRegistry.class);
    private final ActiveLoopContextPublisher publisher = new ActiveLoopContextPublisher(contexts);

    private static Execution execution(int attempts, List<Message> messages) {
        AgentRequest request = AgentRequest.builder()
                .executionId(EXECUTION)
                .runtimeParameters(AgentRuntimeParameters.builder()
                        .attributes(Map.of(ExecutionAttributes.SESSION_ID, String.valueOf(SESSION)))
                        .build())
                .build();
        return Execution.builder().id(EXECUTION).agentRequest(request)
                .modelAttempts(attempts).messages(new ArrayList<>(messages)).build();
    }

    private static LoopContext context(Execution execution) {
        return LoopContext.builder().loopMessages(LoopMessages.builder().execution(execution).build()).build();
    }

    @Test
    void publishesTheCommittedRoundWithItsSessionAndRoundNumber() {
        List<Message> messages = List.of(AiMessageEntity.builder().text("第 4 轮").build());
        Execution execution = execution(4, messages);

        assertSame(InterceptorResult.NONE, publisher.onLoopEnd(context(execution)));

        ArgumentCaptor<List<Message>> published = ArgumentCaptor.forClass(List.class);
        verify(contexts).publish(eq(SESSION), eq(EXECUTION), eq(4), published.capture());
        assertEquals(messages, published.getValue());
    }

    @Test
    void runEndEvictsOnlyItsOwnSnapshot() {
        Execution execution = execution(9, List.of(AiMessageEntity.builder().text("收尾").build()));

        assertSame(InterceptorResult.NONE, publisher.onRunEnd(execution));

        verify(contexts).evict(SESSION, EXECUTION);
        verify(contexts, never()).publish(anyLong(), anyString(), anyInt(), anyList());
    }
}
