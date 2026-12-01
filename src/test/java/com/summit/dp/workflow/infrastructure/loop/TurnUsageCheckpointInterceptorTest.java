package com.summit.dp.workflow.infrastructure.loop;

import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.AgentRuntimeParameters;
import com.summit.core.agent.Execution;
import com.summit.core.conversation.message.TokenUsageEntity;
import com.summit.core.runtime.loop.InterceptorResult;
import com.summit.core.runtime.loop.LoopContext;
import com.summit.core.runtime.loop.LoopMessages;
import com.summit.dp.execution.ExecutionEventMetadata;
import com.summit.dp.turn.application.service.ChatTurnService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * 轮末滚动落库：把执行至今的累计用量覆盖写到轮次，未采集到 / 还没消耗时一律不写。
 *
 * <p>守的是崩溃窗口那条事实 —— 进程在运行中崩溃时终态事件与收口脚本都不会发生，
 * 这一层是轮次上唯一留下的用量。</p>
 */
class TurnUsageCheckpointInterceptorTest {

    private static final String EXECUTION = "9001";
    private static final long ROOT_SESSION = 77L;

    private final ChatTurnService chatTurnService = mock(ChatTurnService.class);
    private final TurnUsageCheckpointInterceptor interceptor =
            new TurnUsageCheckpointInterceptor(chatTurnService);

    private static Execution execution(TokenUsageEntity usage) {
        AgentRequest request = AgentRequest.builder()
                .executionId(EXECUTION)
                .runtimeParameters(AgentRuntimeParameters.builder()
                        .eventMetaData(Map.of(ExecutionEventMetadata.ROOT_SESSION_ID,
                                String.valueOf(ROOT_SESSION)))
                        .build())
                .build();
        return Execution.builder().id(EXECUTION).agentRequest(request).tokenUsage(usage).build();
    }

    private static LoopContext context(Execution execution) {
        return LoopContext.builder().loopMessages(LoopMessages.builder().execution(execution).build()).build();
    }

    @Test
    @DisplayName("顺序排在上下文发布之后：轮末的两条旁路互不依赖，顺序必须由契约固定，不靠注册顺序")
    void runsAfterTheContextPublisher() {
        int publisherOrder = new ActiveLoopContextPublisher(
                mock(com.summit.dp.session.application.service.ActiveLoopContextRegistry.class)).order();

        assertTrue(interceptor.order() > publisherOrder,
                "滚动落库必须排在上下文发布之后，否则同一轮的两条旁路顺序会随注册顺序漂移");
    }

    @Test
    @DisplayName("轮末把累计用量整份覆盖写到轮次，归属取事件的根会话身份")
    void writesCumulativeUsageAtRoundEnd() {
        Execution execution = execution(TokenUsageEntity.of(120, 100, 20));

        assertSame(InterceptorResult.NONE, interceptor.onLoopEnd(context(execution)));

        verify(chatTurnService).refreshUsage(eq(EXECUTION), eq(100L), eq(20L), eq(120L), any(), any(),
                eq(ROOT_SESSION));
    }

    @Test
    @DisplayName("未采集到用量（tokenUsage 为 null）不写：null 是未知，不是 0")
    void skipsWhenUsageWasNeverCollected() {
        assertSame(InterceptorResult.NONE, interceptor.onLoopEnd(context(execution(null))));

        verify(chatTurnService, never()).refreshUsage(anyString(), any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("本轮还没调过模型（累计为 0）不写：不能把未知写实成 0 用量")
    void skipsWhenNothingConsumedYet() {
        assertSame(InterceptorResult.NONE,
                interceptor.onLoopEnd(context(execution(TokenUsageEntity.empty()))));

        verify(chatTurnService, never()).refreshUsage(anyString(), any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("落库失败只记日志：一次旁路写入不能把正常执行判为失败")
    void writeFailureDoesNotBreakTheRound() {
        doThrow(new IllegalStateException("轮次状态已变化"))
                .when(chatTurnService).refreshUsage(anyString(), any(), any(), any(), any(), any(), any());

        assertDoesNotThrow(() -> interceptor.onLoopEnd(context(execution(TokenUsageEntity.of(9, 8, 1)))));
        verify(chatTurnService).refreshUsage(eq(EXECUTION), any(), any(), eq(9L), any(), any(), anyLong());
    }
}
