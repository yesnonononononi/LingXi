package com.summit.dp.workflow;

import com.summit.core.agent.Execution;
import com.summit.core.agent.ExecutionState;
import com.summit.core.conversation.event.ExecutionCompleteEvent;
import com.summit.core.conversation.event.ExecutionResumedEvent;
import com.summit.core.runtime.loop.ExecutionControl;
import com.summit.core.runtime.loop.ExecutionRepository;
import com.summit.dp.agentflow.application.service.WorkflowRunService;
import com.summit.dp.agentflow.application.vo.WorkflowRunVO;
import com.summit.dp.agentflow.domain.model.WorkflowNodeContent;
import com.summit.dp.agentflow.domain.model.WorkflowNodeOutcome;
import com.summit.dp.agentflow.domain.model.WorkflowNodeRun;
import com.summit.dp.agentflow.domain.model.WorkflowNodeRunStatus;
import com.summit.dp.agentflow.domain.model.WorkflowRun;
import com.summit.dp.agentflow.domain.model.WorkflowRunProgress;
import com.summit.dp.agentflow.domain.model.WorkflowRunStatus;
import com.summit.dp.session.domain.repo.SessionRepository;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.workflow.application.agentflow.AgentFlowRunner;
import com.summit.dp.workflow.infrastructure.agentflow.AgentFlowEventPublisher;
import com.summit.dp.workflow.infrastructure.agentflow.AgentFlowExecutionWatcher;
import com.summit.dp.workflow.infrastructure.agentflow.AgentFlowNodeExecutor;
import com.summit.dp.workflow.infrastructure.agentflow.ReadOnlyReviewJudge;
import com.summit.dp.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import com.summit.dp.workflow.infrastructure.stream.EventTransportHub;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 挂起与停止的状态机验证：挂起不算新一次执行、续跑靠事件唤醒、没有驱动线程的运行直接收口。
 *
 * <p>只压三件容易做错的事：挂起把回环预算吃掉、续跑等待错过唤醒、进程重启后的遗留运行点停止没人管。
 * 这些都不会在正常跑一遍里露头，全是在「审批」「点停止」「崩溃重启」时才发作。</p>
 */
class AgentFlowSuspendLifecycleTest {

    private static final Instant NOW = Instant.parse("2026-12-12T08:00:00Z");

    @Test
    @DisplayName("节点挂起不消耗回环预算，续跑与终态都记在同一次执行上")
    void suspendKeepsSingleExecutionAttempt() {
        WorkflowNodeRun node = nodeRun();

        node.applyOutcome(outcome(WorkflowNodeRunStatus.RUNNING, null), NOW);
        assertEquals(1, node.getExecCount(), "第一次进入执行记一次");

        node.applyOutcome(outcome(WorkflowNodeRunStatus.SUSPENDED, "节点执行等人工审批"), NOW);
        assertEquals(WorkflowNodeRunStatus.SUSPENDED, node.getStatus());
        assertNull(node.getEndAt(), "挂起不是收尾，不记结束时间");

        node.applyOutcome(outcome(WorkflowNodeRunStatus.RUNNING, null), NOW);
        assertEquals(1, node.getExecCount(), "挂起续跑是同一次执行，不能把回环次数吃掉");

        node.applyOutcome(outcome(WorkflowNodeRunStatus.SUCCEEDED, null), NOW);
        assertEquals(WorkflowNodeRunStatus.SUCCEEDED, node.getStatus());
        assertEquals(1, node.getExecCount());
        assertNotNull(node.getEndAt());
    }

    @Test
    @DisplayName("审批后在挂起态被取消也能直接落终态；没在执行的节点既不能挂起也不能出结论")
    void suspendedNodeCanEndDirectlyAndIdleNodeRefusesOutcome() {
        WorkflowNodeRun node = nodeRun();
        assertThrows(ClientException.class, () -> node.applyOutcome(
                outcome(WorkflowNodeRunStatus.SUSPENDED, null), NOW), "没在执行的节点不能挂起");

        node.applyOutcome(outcome(WorkflowNodeRunStatus.RUNNING, null), NOW);
        node.applyOutcome(outcome(WorkflowNodeRunStatus.SUSPENDED, null), NOW);
        node.applyOutcome(outcome(WorkflowNodeRunStatus.CANCELLED, "节点执行被取消"), NOW);
        assertEquals(WorkflowNodeRunStatus.CANCELLED, node.getStatus());
        assertEquals(1, node.getExecCount());
    }

    @Test
    @DisplayName("裁判故障挂起不算新一次执行，重试审查回到执行中也不吃掉回环预算")
    void awaitingJudgeDecisionKeepsSingleExecutionAttempt() {
        WorkflowNodeRun node = nodeRun();
        node.applyOutcome(outcome(WorkflowNodeRunStatus.RUNNING, null), NOW);

        node.applyOutcome(outcome(WorkflowNodeRunStatus.AWAITING_JUDGE_DECISION, "只读审查故障: 模型网关不可用"), NOW);
        assertEquals(WorkflowNodeRunStatus.AWAITING_JUDGE_DECISION, node.getStatus());
        assertFalse(node.getStatus().isTerminal(), "等用户拍板不是收尾，界面上还要能点选项");
        assertNull(node.getEndAt());

        node.applyOutcome(outcome(WorkflowNodeRunStatus.RUNNING, null), NOW);
        assertEquals(1, node.getExecCount(), "重试审查不是重新跑节点");

        node.applyOutcome(outcome(WorkflowNodeRunStatus.AWAITING_JUDGE_DECISION, null), NOW);
        node.applyOutcome(outcome(WorkflowNodeRunStatus.SUCCEEDED, null), NOW);
        assertEquals(WorkflowNodeRunStatus.SUCCEEDED, node.getStatus());
        assertNotNull(node.getEndAt());
    }

    @Test
    @DisplayName("运行挂起不是终态：可以继续收成取消，结束时间只在终态记")
    void suspendedRunIsNotTerminal() {
        WorkflowRun run = run();
        run.applyProgress(new WorkflowRunProgress(WorkflowRunStatus.RUNNING, 10L, 0L, 0L), NOW);
        run.applyProgress(new WorkflowRunProgress(WorkflowRunStatus.SUSPENDED, 10L, 0L, 0L), NOW);
        assertEquals(WorkflowRunStatus.SUSPENDED, run.getStatus());
        assertFalse(run.getStatus().isTerminal());
        assertNull(run.getEndAt());

        run.applyProgress(new WorkflowRunProgress(WorkflowRunStatus.CANCELLED, null, 0L, 0L), NOW);
        assertNotNull(run.getEndAt());
        assertThrows(ClientException.class,
                () -> run.applyProgress(new WorkflowRunProgress(WorkflowRunStatus.RUNNING, null, 0L, 0L), NOW));
    }

    @Test
    @DisplayName("续跑等待：已终态立即返回，挂起中等事件唤醒后读到终态")
    void watcherReturnsOnTerminalAndWakesOnEvent() throws Exception {
        ExecutionRepository snapshots = mock(ExecutionRepository.class);
        AgentFlowExecutionWatcher watcher = new AgentFlowExecutionWatcher(snapshots);

        Execution done = execution(ExecutionState.COMPLETED);
        when(snapshots.findById("e-done")).thenReturn(Optional.of(done));
        assertSame(done, watcher.awaitTerminal("e-done"), "终态已经在库里就不该继续等");

        Execution suspended = execution(ExecutionState.SUSPENDED);
        Execution running = execution(ExecutionState.RUNNING);
        when(snapshots.findById("e-wait")).thenReturn(
                Optional.of(suspended),
                Optional.of(running),
                Optional.of(suspended),
                Optional.of(done));
        AtomicInteger resumedCount = new AtomicInteger();
        AtomicInteger reSuspendedCount = new AtomicInteger();
        CompletableFuture<Execution> awaited = CompletableFuture.supplyAsync(() ->
                watcher.awaitTerminal("e-wait", resumedCount::incrementAndGet, reSuspendedCount::incrementAndGet));
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!awaited.isDone() && System.nanoTime() < deadline) {
            // 等待者登记之前的通知会落空，所以按真实事件顺序反复推，直到被接住
            watcher.onExecutionResumed(new ExecutionResumedEvent("e-wait"));
            watcher.onExecutionSuspended(new com.summit.core.conversation.event.ExecutionSuspendedEvent("e-wait"));
            watcher.onExecutionCompleted(new ExecutionCompleteEvent("e-wait", null));
        }
        assertSame(done, awaited.get(1, TimeUnit.SECONDS));
        assertEquals(1, resumedCount.get(), "审批通过离开挂起时应即时通知续跑");
        assertEquals(1, reSuspendedCount.get(), "同一节点再次触发审批应即时通知二次挂起");
    }

    @Test
    @DisplayName("没有驱动线程的运行点停止直接收口为 CANCELLED；已终态的运行不再动")
    void stopClosesOrphanRunDirectly() {
        WorkflowRunService runs = mock(WorkflowRunService.class);
        SessionRepository sessions = mock(SessionRepository.class);
        AgentFlowRunner runner = new AgentFlowRunner(runs, mock(AgentFlowNodeExecutor.class),
                mock(ReadOnlyReviewJudge.class), new AgentFlowEventPublisher(mock(EventTransportHub.class)),
                new SessionExecutionRegistry(), mock(ExecutionControl.class), sessions);

        when(runs.findRun(1L)).thenReturn(runView(1L, "RUNNING"));
        when(runs.progress(eq(1L), any())).thenReturn(runView(1L, "CANCELLED"));
        runner.stop(1L);
        verify(runs).cancelUnfinishedNodes(1L);
        verify(runs).progress(eq(1L), argThat(command -> "CANCELLED".equals(command.status())));

        when(runs.findRun(2L)).thenReturn(runView(2L, "SUCCEEDED"));
        runner.stop(2L);
        verify(runs, never()).progress(eq(2L), any());
    }

    private static Execution execution(ExecutionState state) {
        Execution execution = mock(Execution.class);
        when(execution.getExecutionState()).thenReturn(state);
        return execution;
    }

    private static WorkflowRunVO runView(long id, String status) {
        return new WorkflowRunVO(id, 2L, "发布流水线", 1, 700L, 900L, 10L, 10L, status, 0L, 0L, null, 1,
                null, null, null, null);
    }

    private static WorkflowNodeRun nodeRun() {
        return WorkflowNodeRun.builder()
                .id(1L)
                .workflowRuntimeId(9L)
                .sessionId(700L)
                .templateNodeId(10L)
                .content(new WorkflowNodeContent(11L, "执行者", "实现", "任务正文", null, null, 0, 0, 0))
                .build();
    }

    private static WorkflowRun run() {
        return WorkflowRun.builder()
                .id(9L)
                .workflowId(2L)
                .workflowTitle("发布流水线")
                .workflowVersion(1)
                .sessionId(700L)
                .entryNodeId(10L)
                .build();
    }

    private static WorkflowNodeOutcome outcome(WorkflowNodeRunStatus status, String errMsg) {
        return new WorkflowNodeOutcome(status, null, errMsg, 0L, 0L, null);
    }
}
