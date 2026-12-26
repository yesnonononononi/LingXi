package com.summit.lx.workflow.application.runtime;

import com.summit.core.agent.ExecutionState;
import com.summit.lx.agent.domain.model.AgentKind;
import com.summit.lx.shared.model.AgentPermissionMode;
import com.summit.lx.workflow.application.chat.ExecutionContext;
import com.summit.lx.workflow.application.chat.PreparedChatExecutor;
import com.summit.lx.workflow.application.chat.RequestPreparer;
import com.summit.lx.workflow.application.chat.RuntimeContext;
import com.summit.lx.workflow.application.lifecycle.ExecutionLaunchGateway;
import com.summit.lx.workflow.application.lifecycle.StartupFailureCloser;
import com.summit.lx.workflow.application.turn.TurnPostEndContext;
import com.summit.lx.workflow.application.turn.TurnPostEndProcessor;
import com.summit.lx.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 智能体运行时策略路由器与统一编排底座契约测试。
 */
class AgentKindStrategyRouterTest {

    private record DummyStrategy(String name, Set<AgentKind> supportedKinds) implements AgentKindStrategy {
    }

    @Test
    @DisplayName("同一策略可承接多个分类，allStrategies 自动去重且缺省按 CUSTOM 路由")
    void routesMultipleKindsToSingleStrategyAndDeduplicatesAllStrategies() {
        DummyStrategy local = new DummyStrategy("local", EnumSet.of(AgentKind.SYSTEM, AgentKind.CUSTOM));
        DummyStrategy external = new DummyStrategy("external", EnumSet.of(AgentKind.EXTERNAL));

        AgentKindStrategyRouter<DummyStrategy> router = new AgentKindStrategyRouter<>("测试策略", List.of(local, external));

        assertSame(local, router.require(AgentKind.SYSTEM));
        assertSame(local, router.require(AgentKind.CUSTOM));
        assertSame(local, router.require(null));
        assertSame(external, router.require(AgentKind.EXTERNAL));
        assertEquals(2, router.allStrategies().size());
    }

    @Test
    @DisplayName("同一 AgentKind 重复注册时在装配期立即失败")
    void rejectsDuplicateRegistrationForSameKind() {
        DummyStrategy first = new DummyStrategy("first", EnumSet.of(AgentKind.EXTERNAL));
        DummyStrategy second = new DummyStrategy("second", EnumSet.of(AgentKind.EXTERNAL));

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> new AgentKindStrategyRouter<>("测试策略", List.of(first, second)));
        assertTrue(error.getMessage().contains("EXTERNAL"));
    }

    @Test
    @DisplayName("未注册的 AgentKind 调用 require 时明确失败")
    void throwsClearErrorWhenKindNotRegistered() {
        DummyStrategy local = new DummyStrategy("local", EnumSet.of(AgentKind.CUSTOM));
        AgentKindStrategyRouter<DummyStrategy> router = new AgentKindStrategyRouter<>("测试策略", List.of(local));

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> router.require(AgentKind.EXTERNAL));
        assertTrue(error.getMessage().contains("EXTERNAL"));
    }

    @Test
    @DisplayName("底座统一兜底：任意策略执行失败后仍按序释放槽位、结束根运行并在锁外发布 TurnPostEnd")
    void executorBaseAlwaysReleasesAndPublishesTurnPostEndOnStrategyFailure() {
        RequestPreparer preparer = mock(RequestPreparer.class);
        SessionExecutionRegistry registry = mock(SessionExecutionRegistry.class);
        ExecutionLaunchGateway launchGateway = new ExecutionLaunchGateway(mock(StartupFailureCloser.class));
        TurnPostEndProcessor postEndProcessor = mock(TurnPostEndProcessor.class);

        RootAgentExecutionStrategy failingStrategy = new RootAgentExecutionStrategy() {
            @Override
            public Set<AgentKind> supportedKinds() {
                return EnumSet.of(AgentKind.EXTERNAL);
            }

            @Override
            public RuntimeContext admitExecution(RuntimeContext context) {
                return context;
            }

            @Override
            public RootExecutionOutcome execute(RuntimeContext context) {
                throw new IllegalStateException("远端执行中断");
            }
        };

        PreparedChatExecutor executor = new PreparedChatExecutor(
                preparer, registry, launchGateway, new RootAgentExecutionRouter(List.of(failingStrategy)));
        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        beanFactory.addBean("turnPostEndProcessor", postEndProcessor);
        ReflectionTestUtils.setField(executor, "turnPostEnds",
                beanFactory.getBeanProvider(TurnPostEndProcessor.class));

        RuntimeContext context = new RuntimeContext(
                ExecutionContext.root(900L, "202600001", "/tmp", null, AgentPermissionMode.DELEGATED_APPROVAL),
                new RuntimeContext.AgentSelection(11L, null, AgentKind.EXTERNAL, null),
                RuntimeContext.SessionBinding.beforeAdmission(null, null),
                new RuntimeContext.RunProfile(null, true, AgentPermissionMode.DELEGATED_APPROVAL, false),
                new RuntimeContext.ContextPayload(List.of(), null, null, List.of()));

        assertThrows(IllegalStateException.class, () -> executor.run(context));

        InOrder inOrder = inOrder(registry, postEndProcessor);
        inOrder.verify(registry).forceRelease("202600001");
        inOrder.verify(registry).finishRoot(900L, "202600001");
        ArgumentCaptor<TurnPostEndContext> captor = ArgumentCaptor.forClass(TurnPostEndContext.class);
        inOrder.verify(postEndProcessor).publish(captor.capture());
        assertEquals(ExecutionState.FAILED, captor.getValue().terminalState());
        assertEquals("远端执行中断", captor.getValue().failure());
    }
}
