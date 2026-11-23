package com.summit.dp.workflow.application.lifecycle;

import com.summit.dp.execution.application.service.ExecutionQueryService;
import com.summit.dp.execution.domain.model.ExecutionStatus;
import com.summit.dp.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Collection;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 受理准入判定的回归守卫（原 {@code ChatServiceImplIdleGuardTest}）：判定点已收敛到 {@link RootAdmission}。
 *
 * <p>本用例锁三条不变量（回退即变红）：</p>
 * <ol>
 *   <li><b>查询作用域 = 单个根会话 id</b>：绝不扩大到整棵会话树 —— 否则协作模式下
 *       「子代理仍在跑」会把用户开新一轮挡住。</li>
 *   <li><b>根执行非终态一律拦</b>（单飞约束不变）：CREATED / RUNNING / SUSPENDED 都拒绝，
 *       且挂起给出的是「先处理待审批事项」而不是笼统的「正在执行中」。</li>
 *   <li><b>内存判据优先</b>：运行资格已被占时直接阻断，不再查库 —— 这是热路径上省掉一次 IO 的依据。</li>
 * </ol>
 */
class RootAdmissionGuardTest {

    private static final long ROOT_SESSION_ID = 800L;
    /** 子会话 id：判定作用域里<b>不允许</b>出现它。 */
    private static final long CHILD_SESSION_ID = 555L;

    private final ExecutionQueryService executionQueryService = mock(ExecutionQueryService.class);
    private final SessionExecutionRegistry registry = new SessionExecutionRegistry();
    private final RootAdmission guard = new RootAdmission(registry, executionQueryService);

    private void stubStates(List<ExecutionStatus> states) {
        when(executionQueryService.latestStatesBySession(any()))
                .thenReturn(states == null ? Map.of() : Map.of(ROOT_SESSION_ID, states));
    }

    @Test
    @DisplayName("作用域 = 单个根会话 id：子代理在跑（不在判定范围）不拦用户开新一轮")
    void queriesOnlyRootSessionScopeAndChildRunningDoesNotBlock() {
        // 根执行已终结；子代理的 RUNNING 因 session_id=子会话，不在本次查询结果里。
        stubStates(List.of(ExecutionStatus.COMPLETED));

        assertTrue(guard.check(ROOT_SESSION_ID).allowed(), "子代理在跑不得拦住新一轮（协作模式 P0-4）");

        ArgumentCaptor<Collection<Long>> scope = ArgumentCaptor.forClass(Collection.class);
        verify(executionQueryService).latestStatesBySession(scope.capture());
        assertEquals(List.of(ROOT_SESSION_ID), List.copyOf(scope.getValue()), "只允许查询根会话自身的执行");
        assertFalse(scope.getValue().contains(CHILD_SESSION_ID), "子会话 id 不得进入空闲判定作用域");
    }

    @Test
    @DisplayName("根执行 RUNNING：仍被拒绝（单飞约束对根执行保持不变）")
    void rootRunningStillBlocks() {
        stubStates(List.of(ExecutionStatus.RUNNING));

        AdmissionResult result = guard.check(ROOT_SESSION_ID);
        assertFalse(result.allowed());
        assertEquals(AdmissionBlocker.RUNNING, result.blocker());
    }

    @Test
    @DisplayName("根执行 CREATED（恢复态在跑）：仍被拒绝")
    void rootCreatedStillBlocks() {
        stubStates(List.of(ExecutionStatus.CREATED));

        assertFalse(guard.check(ROOT_SESSION_ID).allowed());
    }

    @Test
    @DisplayName("根执行 SUSPENDED：给出「先处理待审批 / 恢复」而非笼统执行中")
    void rootSuspendedStillBlocksWithSpecificReason() {
        stubStates(List.of(ExecutionStatus.SUSPENDED));

        AdmissionResult result = guard.check(ROOT_SESSION_ID);
        assertFalse(result.allowed());
        assertEquals(AdmissionBlocker.SUSPENDED, result.blocker(), "挂起必须单独一档，文案才能指向恢复动作");
    }

    @Test
    @DisplayName("根会话无执行事实：放行")
    void noExecutionsAllowed() {
        stubStates(null);

        assertTrue(guard.check(ROOT_SESSION_ID).allowed());
    }

    @Test
    @DisplayName("运行资格已占：直接阻断，不再查库")
    void runningRootShortCircuitsBeforeQuery() {
        registry.beginRoot(ROOT_SESSION_ID, "root-1");

        AdmissionResult result = guard.check(ROOT_SESSION_ID);

        assertFalse(result.allowed());
        assertEquals(AdmissionBlocker.RUNNING, result.blocker());
        verify(executionQueryService, never()).latestStatesBySession(any());
    }
}
