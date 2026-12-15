package com.summit.dp.workflow.infrastructure.loop;

import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.AgentRuntimeParameters;
import com.summit.core.agent.ContextSpec;
import com.summit.core.agent.Execution;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.core.conversation.message.Message;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.core.runtime.loop.ExecutionControlSignal;
import com.summit.core.runtime.loop.InterceptorResult;
import com.summit.core.runtime.loop.LoopContext;
import com.summit.core.runtime.loop.LoopMessages;
import com.summit.core.runtime.loop.RoundContextDelta;
import com.summit.dp.execution.ExecutionAttributes;
import com.summit.dp.session.application.port.SessionContextInflightStore;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.*;

/** {@link ContextInflightWalInterceptor} 的增量追加、重写切换与自愈契约测试。 */
class ContextInflightWalInterceptorTest {

    @Test
    void writesBaselineThenAppendsRewritesAndSkipsNone() {
        SessionContextInflightStore store = mock(SessionContextInflightStore.class);
        ContextInflightWalInterceptor interceptor = new ContextInflightWalInterceptor(store);

        List<Message> messages = new ArrayList<>(List.of(
                UserMessageEntity.from("q1"),
                AiMessageEntity.builder().text("a1").build()));
        Execution execution = execution(11L, "3001", messages);
        AtomicReference<RoundContextDelta> deltaRef = new AtomicReference<>();
        LoopContext loopContext = loopContext(execution, deltaRef);

        // 第 1 轮：无游标 → 走 rewrite
        deltaRef.set(RoundContextDelta.appended(1L, 1, 2));
        assertSame(InterceptorResult.NONE, interceptor.onLoopEnd(loopContext));
        verify(store).rewrite(11L, "3001", messages);

        // 第 2 轮：纯追加 → 仅传新增切片走 append
        messages.add(UserMessageEntity.from("q2"));
        messages.add(AiMessageEntity.builder().text("a2").build());
        deltaRef.set(RoundContextDelta.appended(1L, 2, 4));
        when(store.append(eq(11L), eq("3001"), anyList())).thenReturn(true);
        assertSame(InterceptorResult.NONE, interceptor.onLoopEnd(loopContext));
        verify(store).append(eq(11L), eq("3001"), argThat(slice ->
                slice.size() == 2 && "q2".equals(slice.get(0).text()) && "a2".equals(slice.get(1).text())));

        // 第 3 轮：NONE → 零 IO
        deltaRef.set(RoundContextDelta.none(1L, 4));
        assertSame(InterceptorResult.NONE, interceptor.onLoopEnd(loopContext));
        verifyNoMoreInteractions(store);

        // 第 4 轮：REWRITTEN → 重写基线
        List<Message> compacted = new ArrayList<>(List.of(UserMessageEntity.from("summary")));
        execution.replaceMessages(compacted);
        deltaRef.set(RoundContextDelta.rewritten(2L, 1));
        assertSame(InterceptorResult.NONE, interceptor.onLoopEnd(loopContext));
        verify(store).rewrite(11L, "3001", compacted);

        // 终态 onRunEnd：只清内存游标，不删除磁盘 WAL
        interceptor.onRunEnd(execution);
        verify(store, never()).delete(anyLong(), anyString());
        verify(store, never()).deleteAllForSession(anyLong());
    }

    @Test
    void degradesToRewriteWhenAppendFailsOrFileMissingAndRecoversAfterWriteException() {
        SessionContextInflightStore store = mock(SessionContextInflightStore.class);
        ContextInflightWalInterceptor interceptor = new ContextInflightWalInterceptor(store);

        List<Message> messages = new ArrayList<>(List.of(UserMessageEntity.from("q1")));
        Execution execution = execution(12L, "3002", messages);
        AtomicReference<RoundContextDelta> deltaRef = new AtomicReference<>();
        LoopContext loopContext = loopContext(execution, deltaRef);

        // 首次 rewrite 抛异常：绝不阻塞主循环，并清除游标
        doThrow(new IllegalStateException("disk busy")).when(store).rewrite(12L, "3002", messages);
        deltaRef.set(RoundContextDelta.appended(1L, 0, 1));
        assertSame(InterceptorResult.NONE, interceptor.onLoopEnd(loopContext));

        // 下一轮由于上次清掉了游标，仍走 rewrite 自愈
        reset(store);
        messages.add(AiMessageEntity.builder().text("a1").build());
        deltaRef.set(RoundContextDelta.appended(1L, 1, 2));
        assertSame(InterceptorResult.NONE, interceptor.onLoopEnd(loopContext));
        verify(store).rewrite(12L, "3002", messages);

        // 追加时发现磁盘文件被清（如挂起恢复）：append 返回 false 时降级 rewrite
        messages.add(UserMessageEntity.from("q2"));
        deltaRef.set(RoundContextDelta.appended(1L, 2, 3));
        when(store.append(eq(12L), eq("3002"), anyList())).thenReturn(false);
        assertSame(InterceptorResult.NONE, interceptor.onLoopEnd(loopContext));
        verify(store, times(2)).rewrite(12L, "3002", messages);
    }

    private static Execution execution(long sessionId, String executionId, List<Message> messages) {
        AgentRequest request = AgentRequest.builder()
                .contextSpec(ContextSpec.builder().context(messages).build())
                .runtimeParameters(AgentRuntimeParameters.builder()
                        .attributes(Map.of(ExecutionAttributes.SESSION_ID, Long.toString(sessionId)))
                        .build())
                .build();
        return Execution.builder()
                .id(executionId)
                .agentId("agent-1")
                .agentRequest(request)
                .messages(messages)
                .build();
    }

    private static LoopContext loopContext(Execution execution, AtomicReference<RoundContextDelta> deltaRef) {
        return LoopContext.builder()
                .loopMessages(LoopMessages.builder().execution(execution).build())
                .signal(new ExecutionControlSignal(execution.getId()))
                .roundContextDelta(deltaRef::get)
                .build();
    }
}
