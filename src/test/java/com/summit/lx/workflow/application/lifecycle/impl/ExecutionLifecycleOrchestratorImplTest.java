package com.summit.lx.workflow.application.lifecycle.impl;

import com.summit.core.agent.*;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.core.runtime.loop.ExecutionControl;
import com.summit.core.runtime.loop.ExecutionRepository;
import com.summit.lx.execution.application.service.ExecutionLocator;
import com.summit.lx.execution.application.service.ResumeDisposition;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.workflow.application.input.InputAutomationPolicy;
import com.summit.lx.workflow.application.lifecycle.*;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 生命周期编排的动作语义回归。
 *
 * <p>守两件事：<b>手动恢复的同步预检与派发映射</b>（预检只读不改状态，通过后交由协调器异步派发，
 * 并在手动路径上将终结/未决/失败映射为明确拒因）、<b>暂停的竞争容忍</b>（执行刚好结束不算故障）。</p>
 *
 * <p>「启动失败按角色收口」的语义在 {@code StartupFailureCloserTest} 里守 —— 它才是那份口径的实现。</p>
 */
class ExecutionLifecycleOrchestratorImplTest {

    private static final String EXECUTION_ID = "900";
    private static final long EXECUTION_ID_NUMERIC = 900L;
    private static final long SESSION_ID = 500L;

    private final ExecutionRepository executionRepository = mock(ExecutionRepository.class);
    private final ExecutionControl executionControl = mock(ExecutionControl.class);
    private final ExecutionLocator executionLocator = mock(ExecutionLocator.class);
    private final ExecutionResumeCoordinator resumeCoordinator = mock(ExecutionResumeCoordinator.class);
    private final SessionRepository sessionRepository = mock(SessionRepository.class);

    private ExecutionLifecycleOrchestratorImpl orchestrator(List<SuspensionGate> gates) {
        return new ExecutionLifecycleOrchestratorImpl(executionRepository, executionControl, executionLocator,
                new SuspensionGateChain(gates), resumeCoordinator, sessionRepository);
    }

    private ExecutionLifecycleOrchestratorImpl orchestrator() {
        return orchestrator(List.of(new UserPauseSuspensionGate()));
    }

    // ---------------- 暂停 ----------------

    @Test
    @DisplayName("暂停：执行刚好结束属于正常竞争，不报错，后面的执行照常暂停")
    void pauseToleratesExecutionsThatAlreadyExited() {
        when(executionLocator.activeExecutionIds(SESSION_ID)).thenReturn(List.of("1", "2"));
        doThrow(new IllegalStateException("执行尚未运行或已经结束")).when(executionControl).suspend("1");

        orchestrator().pauseSessionExecution(String.valueOf(SESSION_ID));

        verify(executionControl).suspend("2");
    }

    // ---------------- 手动恢复 ----------------

    @Test
    @DisplayName("手动恢复：门禁阻断时既不 save 也不入队，原因原样回给调用方")
    void manualResumeStopsAtTheGate() {
        Execution execution = execution(ExecutionState.SUSPENDED,
                new HashMap<>(Map.of(InputAutomationPolicy.USER_PAUSED, true)));
        when(executionRepository.findById(EXECUTION_ID)).thenReturn(Optional.of(execution));
        // 手动触发不会被暂停门禁拦住，这里换成自定义阻断门禁，专测「预检在动任何状态之前」。
        SuspensionGate blocker = alwaysBlocked("请先处理待审批事项");

        ResumeAcceptResult result = orchestrator(List.of(blocker)).requestResume(
                ResumeRequest.create(EXECUTION_ID, SESSION_ID, ResumeTriggerType.MANUAL_USER_RESUME));

        assertTrue(result.blocked());
        assertEquals("请先处理待审批事项", result.reason());
        verify(executionRepository, never()).save(any());
        verify(resumeCoordinator, never()).accept(anyLong(), any());
    }

    @Test
    @DisplayName("手动恢复：预检只读不改标记，通过后按人工来源交协调器入队")
    void manualResumeEnqueuesAfterPrecheckWithoutClearingMarkers() {
        Execution execution = execution(ExecutionState.SUSPENDED, new HashMap<>(Map.of(
                InputAutomationPolicy.USER_PAUSED, true,
                InputAutomationPolicy.AUTO_ROUNDS, InputAutomationPolicy.MAX_AUTO_ROUNDS)));
        when(executionRepository.findById(EXECUTION_ID)).thenReturn(Optional.of(execution));
        when(resumeCoordinator.accept(EXECUTION_ID_NUMERIC, ResumeTriggerType.MANUAL_USER_RESUME))
                .thenReturn(ResumeDisposition.QUEUED);

        ResumeAcceptResult result = orchestrator().requestResume(
                ResumeRequest.create(EXECUTION_ID, SESSION_ID, ResumeTriggerType.MANUAL_USER_RESUME));

        assertFalse(result.blocked());
        assertEquals(ResumeAcceptResult.ResumeOutcome.QUEUED, result.outcome());
        verify(resumeCoordinator).accept(EXECUTION_ID_NUMERIC, ResumeTriggerType.MANUAL_USER_RESUME);
        verify(executionRepository, never()).save(any());
        assertEquals(Boolean.TRUE, InputAutomationPolicy.attributes(execution).get(InputAutomationPolicy.USER_PAUSED),
                "清暂停标记与落库由 worker 在复检后统一执行，预检不得提前修改状态");
    }

    @Test
    @DisplayName("手动恢复：协调器返回已终结、未决或失败时必须映射为 blocked，运行中幂等放行")
    void manualResumeMapsCoordinatorDispositions() {
        Execution execution = execution(ExecutionState.SUSPENDED, new HashMap<>());
        when(executionRepository.findById(EXECUTION_ID)).thenReturn(Optional.of(execution));

        when(resumeCoordinator.accept(EXECUTION_ID_NUMERIC, ResumeTriggerType.MANUAL_USER_RESUME))
                .thenReturn(ResumeDisposition.RUNNING);
        ResumeAcceptResult running = orchestrator().requestResume(
                ResumeRequest.create(EXECUTION_ID, SESSION_ID, ResumeTriggerType.MANUAL_USER_RESUME));
        assertFalse(running.blocked());
        assertEquals(ResumeAcceptResult.ResumeOutcome.RUNNING, running.outcome());

        when(resumeCoordinator.accept(EXECUTION_ID_NUMERIC, ResumeTriggerType.MANUAL_USER_RESUME))
                .thenReturn(ResumeDisposition.ENDED);
        ResumeAcceptResult ended = orchestrator().requestResume(
                ResumeRequest.create(EXECUTION_ID, SESSION_ID, ResumeTriggerType.MANUAL_USER_RESUME));
        assertTrue(ended.blocked());
        assertEquals("执行已结束，无法恢复", ended.reason());

        when(resumeCoordinator.accept(EXECUTION_ID_NUMERIC, ResumeTriggerType.MANUAL_USER_RESUME))
                .thenReturn(ResumeDisposition.WAITING_OTHER_TOOLS);
        ResumeAcceptResult waiting = orchestrator().requestResume(
                ResumeRequest.create(EXECUTION_ID, SESSION_ID, ResumeTriggerType.MANUAL_USER_RESUME));
        assertTrue(waiting.blocked());
        assertEquals("请先处理待审批事项", waiting.reason());

        when(resumeCoordinator.accept(EXECUTION_ID_NUMERIC, ResumeTriggerType.MANUAL_USER_RESUME))
                .thenReturn(ResumeDisposition.FAILED);
        ResumeAcceptResult failed = orchestrator().requestResume(
                ResumeRequest.create(EXECUTION_ID, SESSION_ID, ResumeTriggerType.MANUAL_USER_RESUME));
        assertTrue(failed.blocked());
        assertEquals("恢复派发失败", failed.reason());
    }

    @Test
    @DisplayName("手动恢复：非挂起态回明确业务原因，不动状态")
    void manualResumeRequiresSuspendedState() {
        when(executionRepository.findById(EXECUTION_ID))
                .thenReturn(Optional.of(execution(ExecutionState.RUNNING, new HashMap<>())));

        ResumeAcceptResult result = orchestrator().requestResume(
                ResumeRequest.create(EXECUTION_ID, SESSION_ID, ResumeTriggerType.MANUAL_USER_RESUME));

        assertTrue(result.blocked());
        assertEquals("执行不可以恢复", result.reason());
        verify(executionRepository, never()).save(any());
    }

    @Test
    @DisplayName("手动恢复：执行不存在回「没有可恢复的执行」")
    void manualResumeWithoutExecutionIsBlocked() {
        when(executionRepository.findById(EXECUTION_ID)).thenReturn(Optional.empty());

        ResumeAcceptResult result = orchestrator().requestResume(
                ResumeRequest.create(EXECUTION_ID, SESSION_ID, ResumeTriggerType.MANUAL_USER_RESUME));

        assertTrue(result.blocked());
        assertEquals("该会话没有可恢复的执行", result.reason());
    }

    // ---------------- 自动触发 ----------------

    @Test
    @DisplayName("自动触发：入队口径原样映射回执，且触发来源原样传给消费端")
    void automaticTriggerMapsDispositions() {
        when(resumeCoordinator.accept(anyLong(), eq(ResumeTriggerType.AUTO_INPUT_WAKEUP)))
                .thenReturn(ResumeDisposition.QUEUED);
        assertEquals(ResumeAcceptResult.ResumeOutcome.QUEUED, orchestrator().requestResume(
                ResumeRequest.create(EXECUTION_ID, SESSION_ID, ResumeTriggerType.AUTO_INPUT_WAKEUP)).outcome());

        when(resumeCoordinator.accept(anyLong(), eq(ResumeTriggerType.AUTO_INPUT_WAKEUP)))
                .thenReturn(ResumeDisposition.WAITING_OTHER_TOOLS);
        assertEquals(ResumeAcceptResult.ResumeOutcome.WAITING_UNRESOLVED, orchestrator().requestResume(
                ResumeRequest.create(EXECUTION_ID, SESSION_ID, ResumeTriggerType.AUTO_INPUT_WAKEUP)).outcome());

        when(resumeCoordinator.accept(anyLong(), eq(ResumeTriggerType.AUTO_INPUT_WAKEUP)))
                .thenReturn(ResumeDisposition.RUNNING);
        assertEquals(ResumeAcceptResult.ResumeOutcome.RUNNING, orchestrator().requestResume(
                ResumeRequest.create(EXECUTION_ID, SESSION_ID, ResumeTriggerType.AUTO_INPUT_WAKEUP)).outcome());

        when(resumeCoordinator.accept(anyLong(), eq(ResumeTriggerType.AUTO_INPUT_WAKEUP)))
                .thenReturn(ResumeDisposition.ENDED);
        assertEquals(ResumeAcceptResult.ResumeOutcome.ENDED, orchestrator().requestResume(
                ResumeRequest.create(EXECUTION_ID, SESSION_ID, ResumeTriggerType.AUTO_INPUT_WAKEUP)).outcome());
    }

    @Test
    @DisplayName("人工决策经编排器入队：传给消费端的来源必须是人工，不能退化成自动唤醒")
    void approvalDecisionKeepsHumanTriggerWhenQueued() {
        when(resumeCoordinator.accept(anyLong(), eq(ResumeTriggerType.APPROVAL_DECISION)))
                .thenReturn(ResumeDisposition.QUEUED);

        ResumeAcceptResult result = orchestrator().requestResume(
                ResumeRequest.create(EXECUTION_ID, SESSION_ID, ResumeTriggerType.APPROVAL_DECISION));

        assertEquals(ResumeAcceptResult.ResumeOutcome.QUEUED, result.outcome());
        verify(resumeCoordinator).accept(EXECUTION_ID_NUMERIC, ResumeTriggerType.APPROVAL_DECISION);
    }

    private static SuspensionGate alwaysBlocked(String reason) {
        return new SuspensionGate() {
            @Override
            public int order() {
                return 100;
            }

            @Override
            public GateCheckResult checkResumeReadiness(Execution execution, ResumeTriggerType triggerType) {
                return GateCheckResult.blocked(reason);
            }

            @Override
            public void clearSuspensionState(Execution execution, ResumeTriggerType triggerType) {
                // 阻断型门禁没有痕迹要清。
            }
        };
    }

    private static Execution execution(ExecutionState state, Map<String, Object> attributes) {
        AgentRequest request = AgentRequest.builder().executionId(EXECUTION_ID)
                .contextSpec(ContextSpec.builder().context(List.of(UserMessageEntity.from("hi"))).build())
                .runtimeParameters(AgentRuntimeParameters.builder().attributes(attributes).build())
                .build();
        return Execution.builder().id(EXECUTION_ID).agentId("chatAgent").agentRequest(request)
                .executionState(state).build();
    }
}
