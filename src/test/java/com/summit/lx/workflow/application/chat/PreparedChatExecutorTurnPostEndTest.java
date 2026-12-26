package com.summit.lx.workflow.application.chat;

import com.summit.core.agent.ExecutionState;
import com.summit.core.runtime.loop.ExecutionControl;
import com.summit.lx.acp.domain.AcpPeer;
import com.summit.lx.session.application.service.ModelContextService;
import com.summit.lx.shared.support.ObjectProviderStub;
import com.summit.lx.shared.vo.SessionVO;
import com.summit.lx.shared.model.AgentPermissionMode;
import com.summit.lx.agent.domain.model.AgentKind;
import com.summit.lx.workflow.application.lifecycle.ExecutionLaunchGateway;
import com.summit.lx.workflow.application.lifecycle.StartupFailureCloser;
import com.summit.lx.workflow.application.runtime.RootAgentExecutionRouter;
import com.summit.lx.workflow.application.turn.TurnPostEndContext;
import com.summit.lx.workflow.application.turn.TurnPostEndListener;
import com.summit.lx.workflow.application.turn.TurnPostEndProcessor;
import com.summit.lx.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 「上一轮结束」事件的发布时机：**必须在释放运行资格、退出会话锁之后**。
 *
 * <p>这条错了不会报错，只会表现成「排队消息永远不发出」—— 下游接力查到
 * {@code isRootRunning} 仍是 true，就把自己静默跳过。所以只能靠断言钉住顺序。</p>
 */
class PreparedChatExecutorTurnPostEndTest {

    private static final long SESSION = 500L;
    private static final String EXECUTION_ID = "2105000000000000001";

    private final SessionExecutionRegistry registry = new SessionExecutionRegistry();
    private final PreparedChatExecutor executor = new PreparedChatExecutor(
            mock(AgentWorkflowOrchestrator.class), mock(RequestPreparer.class),
            mock(ModelContextService.class), registry,
            mock(ExecutionControl.class), mock(StartupFailureCloser.class));

    private static RuntimeContext context() {
        ExecutionContext executionContext = ExecutionContext.root(SESSION, EXECUTION_ID,
                null, 7L, AgentPermissionMode.FULL_ACCESS);
        return RuntimeContextTestSupport.beforeAdmission(executionContext, null, null,
                SessionVO.builder().id(SESSION).build(), List.of(), null, null,
                AgentPermissionMode.FULL_ACCESS, false, null);
    }

    private void installTurnPostEnds(TurnPostEndListener listener) throws ReflectiveOperationException {
        Field field = PreparedChatExecutor.class.getDeclaredField("turnPostEnds");
        field.setAccessible(true);
        field.set(executor, ObjectProviderStub.<TurnPostEndProcessor>of(
                List.of(new TurnPostEndProcessor(ObjectProviderStub.of(List.of(listener))))));
    }

    @Test
    void publishesAfterTheRunSlotIsReleased() throws ReflectiveOperationException {
        AtomicInteger published = new AtomicInteger();
        AtomicBoolean rootRunning = new AtomicBoolean(true);
        installTurnPostEnds(new TurnPostEndListener() {
            @Override
            public int order() {
                return 0;
            }

            @Override
            public void onTurnEnded(TurnPostEndContext context) {
                published.incrementAndGet();
                rootRunning.set(registry.isRootRunning(SESSION));
            }
        });
        registry.beginRoot(SESSION, EXECUTION_ID);

        assertThrows(IllegalStateException.class, () -> executor.run(context()));

        assertEquals(1, published.get(), "一轮结束必须恰好发一次事件");
        assertFalse(rootRunning.get(),
                "事件必须在释放运行资格之后发布：在锁内发布会让接力把自己跳过，排队消息永远发不出去");
    }

    private PreparedChatExecutor executorWithExternalStrategy(ExternalRootExecutor externalRootExecutor) {
        return new PreparedChatExecutor(
                mock(RequestPreparer.class),
                registry,
                new ExecutionLaunchGateway(mock(StartupFailureCloser.class)),
                new RootAgentExecutionRouter(List.of(externalRootExecutor)));
    }

    private void installTurnPostEndsOn(PreparedChatExecutor target, TurnPostEndListener listener)
            throws ReflectiveOperationException {
        Field field = PreparedChatExecutor.class.getDeclaredField("turnPostEnds");
        field.setAccessible(true);
        field.set(target, ObjectProviderStub.<TurnPostEndProcessor>of(
                List.of(new TurnPostEndProcessor(ObjectProviderStub.of(List.of(listener))))));
    }

    private static RuntimeContext externalContext() {
        ExecutionContext executionContext = ExecutionContext.root(SESSION, EXECUTION_ID,
                "/repo", null, AgentPermissionMode.FULL_ACCESS);
        AcpPeer peer = AcpPeer.builder().peerKey("gemini").name("Gemini CLI").command("gemini").build();
        return new RuntimeContext(
                executionContext,
                new RuntimeContext.AgentSelection(88L, null, peer),
                RuntimeContext.SessionBinding.beforeAdmission(SessionVO.builder().id(SESSION).build(), null),
                new RuntimeContext.RunProfile(
                        new RuntimeContext.RunProfile.ModelBinding(null, true),
                        new RuntimeContext.RunProfile.IntentProfile(AgentPermissionMode.FULL_ACCESS, false),
                        RuntimeContext.RunProfile.ScheduleBinding.interactive()),
                new RuntimeContext.ContextPayload(List.of(), null, null, List.of()));
    }

    @Test
    void externalRootFailureStillPublishesAfterRunSlotIsReleased() throws ReflectiveOperationException {
        ExternalRootExecutor external = mock(ExternalRootExecutor.class);
        when(external.supportedKinds()).thenReturn(java.util.EnumSet.of(AgentKind.EXTERNAL));
        when(external.execute(any())).thenThrow(new IllegalStateException("外部进程启动崩了"));
        PreparedChatExecutor externalExecutor = executorWithExternalStrategy(external);

        AtomicInteger published = new AtomicInteger();
        AtomicBoolean rootRunning = new AtomicBoolean(true);
        AtomicReference<TurnPostEndContext> captured = new AtomicReference<>();
        installTurnPostEndsOn(externalExecutor, new TurnPostEndListener() {
            @Override
            public int order() {
                return 0;
            }

            @Override
            public void onTurnEnded(TurnPostEndContext context) {
                published.incrementAndGet();
                rootRunning.set(registry.isRootRunning(SESSION));
                captured.set(context);
            }
        });
        registry.beginRoot(SESSION, EXECUTION_ID);

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> externalExecutor.run(externalContext()));

        assertEquals("外部进程启动崩了", failure.getMessage());
        assertEquals(1, published.get(), "外部根执行抛异常时也必须恰好发一次轮次后置事件");
        assertFalse(rootRunning.get(), "事件必须在 finishRoot 释放运行资格之后发布");
        assertNotNull(captured.get());
        assertEquals(ExecutionState.FAILED, captured.get().terminalState());
        assertEquals("外部进程启动崩了", captured.get().failure());
    }

    @Test
    void listenerFailureNeverChangesTheRunOutcome() throws ReflectiveOperationException {
        installTurnPostEnds(new TurnPostEndListener() {
            @Override
            public int order() {
                return 0;
            }

            @Override
            public void onTurnEnded(TurnPostEndContext context) {
                throw new IllegalStateException("后置处理崩了");
            }
        });
        registry.beginRoot(SESSION, EXECUTION_ID);

        IllegalStateException failure = assertThrows(IllegalStateException.class, () -> executor.run(context()));

        assertEquals("执行未登记：受理事务必须先创建执行", failure.getMessage(),
                "后置处理失败不能把已经跑完的轮次改写成另一个失败原因");
    }
}
