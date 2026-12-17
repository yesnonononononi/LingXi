package com.summit.dp.workflow;

import com.summit.core.runtime.loop.ExecutionControl;
import com.summit.dp.agentflow.application.command.WorkflowNodeRunCommand;
import com.summit.dp.agentflow.application.command.WorkflowRunCreateCommand;
import com.summit.dp.agentflow.application.command.WorkflowRunProgressCommand;
import com.summit.dp.agentflow.application.service.WorkflowRunService;
import com.summit.dp.agentflow.application.vo.WorkflowNodeRunVO;
import com.summit.dp.agentflow.application.vo.WorkflowRunVO;
import com.summit.dp.agentflow.domain.model.WorkflowNodeContent;
import com.summit.dp.agentflow.domain.model.WorkflowNodeOutcome;
import com.summit.dp.agentflow.domain.model.WorkflowNodeRun;
import com.summit.dp.agentflow.domain.model.WorkflowNodeRunStatus;
import com.summit.dp.agentflow.domain.model.WorkflowRun;
import com.summit.dp.agentflow.domain.model.WorkflowRunProgress;
import com.summit.dp.agentflow.domain.model.WorkflowRunStatus;
import com.summit.dp.agentflow.domain.model.WorkflowRequirement;
import com.summit.dp.agentflow.application.command.WorkflowRequirementCommand;
import com.summit.dp.workflow.application.agentflow.AgentFlowJudgeDecision;
import com.summit.dp.workflow.application.agentflow.AgentFlowRunner;
import com.summit.dp.workflow.application.agentflow.AgentFlowStartCommand;
import com.summit.dp.workflow.infrastructure.agentflow.AgentFlowEventPublisher;
import com.summit.dp.workflow.infrastructure.agentflow.AgentFlowEventPublisher.JudgePayload;
import com.summit.dp.workflow.infrastructure.agentflow.AgentFlowNodeExecutor;
import com.summit.dp.workflow.infrastructure.agentflow.AgentFlowNodeOutcome;
import com.summit.dp.workflow.infrastructure.agentflow.AgentFlowNodeResult;
import com.summit.dp.workflow.infrastructure.agentflow.ReadOnlyReviewJudge;
import com.summit.dp.workflow.infrastructure.agentflow.ReviewRequest;
import com.summit.dp.workflow.infrastructure.agentflow.ReviewVerdict;
import com.summit.dp.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import com.summit.dp.workflow.infrastructure.stream.EventTransportHub;
import com.summit.dp.workspace.application.service.WorkspaceService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 工作流裁判实时事件验证：进入只读审查推 {@code workflow.judge.started}，
 * 得出结论（通过 / 不通过 / 故障）推 {@code workflow.judge.finished}，重试递增 attempt，无失败分支不推。
 */
class AgentFlowJudgeEventTest {

    private static final long SESSION_ID = 700L;
    private static final long WORKFLOW_ID = 10L;
    private static final long RUN_ID = 900L;
    /** 夹具需求：节点输入与只读裁判都得拿到这两项。 */
    private static final String REQUIREMENT_GOAL = "给登录页补审计日志";
    private static final String REQUIREMENT_ATTACHMENT = "docs/auth.md";
    /** 夹具验收标准：只交给只读裁判，不进节点执行。 */
    private static final String NODE_ACCEPTANCE_CRITERIA = "单测覆盖失败分支且全绿";

    @Test
    @DisplayName("配了失败分支且裁判通过：在节点结束前成对推送 started 与 PASSED")
    void emitsJudgeStartedAndPassedBeforeNodeFinished() throws Exception {
        EventRecorder recorder = new EventRecorder();
        InMemoryRunService runService = new InMemoryRunService(true);
        AgentFlowNodeExecutor executor = completedExecutor();
        ReadOnlyReviewJudge judge = mock(ReadOnlyReviewJudge.class);
        when(judge.judge(any())).thenReturn(ReviewVerdict.ok());

        AgentFlowRunner runner = newRunner(runService, executor, judge, recorder.hub());
        try {
            runner.start(WORKFLOW_ID, startCommand());
            assertTrue(recorder.awaitTerminal(5), "运行应正常收口");
            assertEquals(Set.of(RUN_ID), recorder.buckets(),
                    "运行、节点、边与裁判事件全部落在运行标识自己的桶里");

            List<PublishedEvent> judgeEvents = recorder.judgeEvents();
            assertEquals(2, judgeEvents.size());
            assertEquals(AgentFlowEventPublisher.JUDGE_STARTED, judgeEvents.get(0).name());
            assertEquals(AgentFlowEventPublisher.JUDGE_FINISHED, judgeEvents.get(1).name());

            JudgePayload started = assertInstanceOf(JudgePayload.class, judgeEvents.get(0).payload());
            assertEquals(RUN_ID, started.runId());
            assertEquals(101L, started.nodeRunId());
            assertEquals(1, started.execCount());
            assertEquals(1, started.attempt());
            assertNull(started.outcome());
            assertNull(started.durationMs());

            JudgePayload finished = assertInstanceOf(JudgePayload.class, judgeEvents.get(1).payload());
            assertEquals(1, finished.attempt());
            assertEquals("PASSED", finished.outcome());
            assertNotNull(finished.durationMs());
            assertTrue(finished.durationMs() >= 0L);

            assertTrue(recorder.indexOf(AgentFlowEventPublisher.JUDGE_FINISHED)
                    < recorder.indexOf(AgentFlowEventPublisher.NODE_FINISHED), "裁判结束应早于节点落终态");
        } finally {
            runner.close();
        }
    }

    @Test
    @DisplayName("配了失败分支且裁判不通过：推送 FAILED 与差距原因，并走失败分支跳转")
    void emitsJudgeFailedAndRoutesFailureBranch() throws Exception {
        EventRecorder recorder = new EventRecorder();
        InMemoryRunService runService = new InMemoryRunService(true);
        AgentFlowNodeExecutor executor = completedExecutor();
        ReadOnlyReviewJudge judge = mock(ReadOnlyReviewJudge.class);
        when(judge.judge(any())).thenReturn(ReviewVerdict.failed("单测未通过"));

        AgentFlowRunner runner = newRunner(runService, executor, judge, recorder.hub());
        try {
            runner.start(WORKFLOW_ID, startCommand());
            assertTrue(recorder.awaitTerminal(5), "运行应走完失败分支收口");

            List<PublishedEvent> judgeEvents = recorder.judgeEvents();
            assertEquals(2, judgeEvents.size());
            JudgePayload finished = assertInstanceOf(JudgePayload.class, judgeEvents.get(1).payload());
            assertEquals("FAILED", finished.outcome());
            assertEquals("单测未通过", finished.reason());
            assertEquals(WorkflowNodeRunStatus.FAILED.name(), runService.findNode(101L).status());
            assertEquals(WorkflowNodeRunStatus.SUCCEEDED.name(), runService.findNode(102L).status());
        } finally {
            runner.close();
        }
    }

    @Test
    @DisplayName("裁判故障后用户选重试审查：推送两轮成对事件且 attempt 递增、不消耗节点执行次数")
    void emitsRetryJudgeAttemptsWithoutIncrementingExecCount() throws Exception {
        EventRecorder recorder = new EventRecorder();
        InMemoryRunService runService = new InMemoryRunService(true);
        AgentFlowNodeExecutor executor = completedExecutor();
        ReadOnlyReviewJudge judge = mock(ReadOnlyReviewJudge.class);
        when(judge.judge(any()))
                .thenReturn(ReviewVerdict.fault("网关超时"))
                .thenReturn(ReviewVerdict.ok());

        AgentFlowRunner runner = newRunner(runService, executor, judge, recorder.hub());
        try {
            runner.start(WORKFLOW_ID, startCommand());
            assertTrue(recorder.awaitSuspended(5), "首次裁判故障后应挂起等用户拍板");

            runner.decideJudgeFault(RUN_ID, AgentFlowJudgeDecision.RETRY_JUDGE);
            assertTrue(recorder.awaitTerminal(5), "重试审查通过后运行应正常收口");

            List<PublishedEvent> judgeEvents = recorder.judgeEvents();
            assertEquals(4, judgeEvents.size());
            JudgePayload firstDone = assertInstanceOf(JudgePayload.class, judgeEvents.get(1).payload());
            assertEquals(1, firstDone.attempt());
            assertEquals(1, firstDone.execCount());
            assertEquals("FAULT", firstDone.outcome());
            assertEquals("网关超时", firstDone.reason());

            JudgePayload secondStart = assertInstanceOf(JudgePayload.class, judgeEvents.get(2).payload());
            assertEquals(2, secondStart.attempt());
            assertEquals(1, secondStart.execCount());

            JudgePayload secondDone = assertInstanceOf(JudgePayload.class, judgeEvents.get(3).payload());
            assertEquals(2, secondDone.attempt());
            assertEquals(1, secondDone.execCount());
            assertEquals("PASSED", secondDone.outcome());
        } finally {
            runner.close();
        }
    }

    @Test
    @DisplayName("未配失败分支的节点：正常跑完不触发只读裁判，也不发送裁判事件")
    void skipsJudgeEventsWhenNoFailureBranchConfigured() throws Exception {
        EventRecorder recorder = new EventRecorder();
        InMemoryRunService runService = new InMemoryRunService(false);
        AgentFlowNodeExecutor executor = completedExecutor();
        ReadOnlyReviewJudge judge = mock(ReadOnlyReviewJudge.class);

        AgentFlowRunner runner = newRunner(runService, executor, judge, recorder.hub());
        try {
            runner.start(WORKFLOW_ID, startCommand());
            assertTrue(recorder.awaitTerminal(5), "运行应直接完成");
            assertTrue(recorder.judgeEvents().isEmpty(), "无失败分支不应发出裁判开始/结束事件");
        } finally {
            runner.close();
        }
    }

    @Test
    @DisplayName("节点命令审批挂起后恢复：挂起与续跑事件同样落在运行标识自己的桶里")
    void eventsStayInRunBucketAcrossSuspendAndResume() throws Exception {
        EventRecorder recorder = new EventRecorder();
        InMemoryRunService runService = new InMemoryRunService(false);
        AgentFlowNodeExecutor executor = mock(AgentFlowNodeExecutor.class);
        when(executor.execute(any(), any(), anyString(), any())).thenReturn(new AgentFlowNodeResult(
                AgentFlowNodeOutcome.SUSPENDED, "exec-9", null, "节点执行等人工审批",
                10L, 0L, 900L, 55L, ""));
        when(executor.awaitTerminal(any(), any(), any())).thenAnswer(invocation -> {
            // 用户在画布内联检查器里批了这条命令：框架沿原执行接着跑完，调度方收到续跑回调
            invocation.getArgument(1, Runnable.class).run();
            return new AgentFlowNodeResult(AgentFlowNodeOutcome.COMPLETED, "exec-9", "已完成实现", null,
                    120L, 45L, 250L, 55L, "改过文件: Foo.java");
        });

        AgentFlowRunner runner = newRunner(runService, executor, mock(ReadOnlyReviewJudge.class), recorder.hub());
        try {
            runner.start(WORKFLOW_ID, startCommand());
            assertTrue(recorder.awaitTerminal(5), "审批通过后运行应正常收口");
            assertEquals(Set.of(RUN_ID), recorder.buckets(), "挂起与续跑事件都按运行标识分桶");
            assertTrue(recorder.indexOf(AgentFlowEventPublisher.RUN_SUSPENDED)
                            < recorder.indexOf(AgentFlowEventPublisher.RUN_RESUMED),
                    "挂起必须早于续跑：界面靠这对事件切内联审批卡");
        } finally {
            runner.close();
        }
    }

    @Test
    @DisplayName("需求描述：启动时冻结的需求同时进节点输入与只读裁判准则")
    void requirementReachesNodeInputAndJudgeCriteria() throws Exception {
        EventRecorder recorder = new EventRecorder();
        InMemoryRunService runService = new InMemoryRunService(true);
        AgentFlowNodeExecutor executor = completedExecutor();
        ReadOnlyReviewJudge judge = mock(ReadOnlyReviewJudge.class);
        when(judge.judge(any())).thenReturn(ReviewVerdict.ok());

        AgentFlowRunner runner = newRunner(runService, executor, judge, recorder.hub());
        try {
            runner.start(WORKFLOW_ID, startCommand());
            assertTrue(recorder.awaitTerminal(5), "运行应正常收口");

            ArgumentCaptor<String> nodeInput = ArgumentCaptor.forClass(String.class);
            verify(executor).execute(any(), any(), nodeInput.capture(), any());
            String expected = requirement().toPromptBlock();
            assertTrue(nodeInput.getValue().contains(expected),
                    "节点输入必须带上本次需求：实际=" + nodeInput.getValue());

            ArgumentCaptor<ReviewRequest> review = ArgumentCaptor.forClass(ReviewRequest.class);
            verify(judge).judge(review.capture());
            assertTrue(review.getValue().criteria().contains(expected),
                    "裁判准则必须带上本次需求，不能只拿节点任务自己脑补标准");
        } finally {
            runner.close();
        }
    }

    @Test
    @DisplayName("节点验收标准：只进只读裁判请求，不进节点输入")
    void nodeAcceptanceCriteriaReachesJudgeOnly() throws Exception {
        EventRecorder recorder = new EventRecorder();
        InMemoryRunService runService = new InMemoryRunService(true);
        AgentFlowNodeExecutor executor = completedExecutor();
        ReadOnlyReviewJudge judge = mock(ReadOnlyReviewJudge.class);
        when(judge.judge(any())).thenReturn(ReviewVerdict.ok());

        AgentFlowRunner runner = newRunner(runService, executor, judge, recorder.hub());
        try {
            runner.start(WORKFLOW_ID, startCommand());
            assertTrue(recorder.awaitTerminal(5), "运行应正常收口");

            ArgumentCaptor<String> nodeInput = ArgumentCaptor.forClass(String.class);
            verify(executor).execute(any(), any(), nodeInput.capture(), any());
            assertFalse(nodeInput.getValue().contains(NODE_ACCEPTANCE_CRITERIA),
                    "验收标准是裁判的判据，不能抖给节点自己当任务：实际=" + nodeInput.getValue());

            ArgumentCaptor<ReviewRequest> review = ArgumentCaptor.forClass(ReviewRequest.class);
            verify(judge).judge(review.capture());
            assertEquals(NODE_ACCEPTANCE_CRITERIA, review.getValue().acceptanceCriteria(),
                    "裁判请求必须带上本节点自定义的验收标准");
        } finally {
            runner.close();
        }
    }

    private static AgentFlowStartCommand startCommand() {
        return new AgentFlowStartCommand(null,
                new WorkflowRequirementCommand(REQUIREMENT_GOAL, null, null, null, List.of(REQUIREMENT_ATTACHMENT)));
    }

    private static WorkflowRequirement requirement() {
        return new WorkflowRequirement(REQUIREMENT_GOAL, null, null, null, List.of(REQUIREMENT_ATTACHMENT));
    }

    private static AgentFlowRunner newRunner(WorkflowRunService runs, AgentFlowNodeExecutor executor,
                                             ReadOnlyReviewJudge judge, EventTransportHub hub) {
        return new AgentFlowRunner(runs, executor, judge, new AgentFlowEventPublisher(hub),
                new SessionExecutionRegistry(), mock(ExecutionControl.class), mock(WorkspaceService.class));
    }

    private static AgentFlowNodeExecutor completedExecutor() {
        AgentFlowNodeExecutor executor = mock(AgentFlowNodeExecutor.class);
        when(executor.execute(any(), any(), anyString(), any())).thenReturn(new AgentFlowNodeResult(
                AgentFlowNodeOutcome.COMPLETED, "exec-1", "已完成实现", null,
                120L, 45L, 250L, 55L, "改过文件: Foo.java"));
        return executor;
    }

    private record PublishedEvent(String name, Object payload) {
    }

    private static final class EventRecorder {

        private final List<PublishedEvent> events = new CopyOnWriteArrayList<>();
        private final Set<Long> buckets = new CopyOnWriteArraySet<>();
        private final CountDownLatch suspendedLatch = new CountDownLatch(1);
        private final CountDownLatch terminalLatch = new CountDownLatch(1);

        EventTransportHub hub() {
            EventTransportHub hub = mock(EventTransportHub.class);
            doAnswer(invocation -> {
                buckets.add(invocation.getArgument(0, Long.class));
                String name = invocation.getArgument(1, String.class);
                Object payload = invocation.getArgument(2);
                events.add(new PublishedEvent(name, payload));
                if (AgentFlowEventPublisher.RUN_SUSPENDED.equals(name)) {
                    suspendedLatch.countDown();
                } else if (AgentFlowEventPublisher.RUN_FINISHED.equals(name)) {
                    terminalLatch.countDown();
                }
                return null;
            }).when(hub).publishBusiness(anyLong(), anyString(), any());
            return hub;
        }

        Set<Long> buckets() {
            return buckets;
        }

        boolean awaitSuspended(long seconds) throws InterruptedException {
            return suspendedLatch.await(seconds, TimeUnit.SECONDS);
        }

        boolean awaitTerminal(long seconds) throws InterruptedException {
            return terminalLatch.await(seconds, TimeUnit.SECONDS);
        }

        List<PublishedEvent> judgeEvents() {
            return events.stream()
                    .filter(e -> AgentFlowEventPublisher.JUDGE_STARTED.equals(e.name())
                            || AgentFlowEventPublisher.JUDGE_FINISHED.equals(e.name()))
                    .toList();
        }

        int indexOf(String name) {
            for (int i = 0; i < events.size(); i++) {
                if (name.equals(events.get(i).name())) {
                    return i;
                }
            }
            return -1;
        }
    }

    private static final class InMemoryRunService implements WorkflowRunService {

        private final WorkflowRun run;
        private final Map<Long, WorkflowNodeRun> nodes = new LinkedHashMap<>();

        InMemoryRunService(boolean withFailBranch) {
            this.run = WorkflowRun.builder()
                    .id(RUN_ID)
                    .workflowId(WORKFLOW_ID)
                    .workflowTitle("裁判事件测试流")
                    .workflowVersion(1)
                    .requirement(requirement())
                    .sessionId(SESSION_ID)
                    .entryNodeId(101L)
                    .build();
            nodes.put(101L, WorkflowNodeRun.builder()
                    .id(101L)
                    .workflowRuntimeId(RUN_ID)
                    .sessionId(SESSION_ID)
                    .templateNodeId(1001L)
                    .content(new WorkflowNodeContent(11L, "Coder", "编码节点", "完成编码并跑单测",
                            NODE_ACCEPTANCE_CRITERIA, null, withFailBranch ? 1002L : null, 0, 0, 0))
                    .build());
            if (withFailBranch) {
                nodes.put(102L, WorkflowNodeRun.builder()
                        .id(102L)
                        .workflowRuntimeId(RUN_ID)
                        .sessionId(SESSION_ID)
                        .templateNodeId(1002L)
                        .content(new WorkflowNodeContent(11L, "Fixer", "修复节点", "修复问题并结束",
                                null, null, null, 1, 240, 0))
                        .build());
            }
        }

        @Override
        public synchronized WorkflowRunVO create(WorkflowRunCreateCommand command) {
            return WorkflowRunVO.from(run);
        }

        @Override
        public synchronized WorkflowRunVO findRun(long runId) {
            return WorkflowRunVO.from(run);
        }

        @Override
        public synchronized List<WorkflowRunVO> listRuns(Long workspaceId, Long workflowId, String status) {
            return List.of(WorkflowRunVO.from(run));
        }

        @Override
        public synchronized List<WorkflowNodeRunVO> listNodeRuns(long runId) {
            return nodes.values().stream().map(WorkflowNodeRunVO::from).toList();
        }

        @Override
        public synchronized WorkflowNodeRunVO updateNodeRun(long nodeRunId, WorkflowNodeRunCommand command) {
            WorkflowNodeRun node = nodes.get(nodeRunId);
            node.applyOutcome(new WorkflowNodeOutcome(
                    WorkflowNodeRunStatus.parse(command.status()),
                    command.output(),
                    command.errMsg(),
                    command.inputTokens(),
                    command.outputTokens(),
                    command.durationMs()), Instant.now());
            return WorkflowNodeRunVO.from(node);
        }

        @Override
        public synchronized WorkflowNodeRunVO bindNodeSubSession(long nodeRunId, long subSessionId) {
            WorkflowNodeRun node = nodes.get(nodeRunId);
            node.bindSubSession(subSessionId, Instant.now());
            return WorkflowNodeRunVO.from(node);
        }

        @Override
        public synchronized WorkflowRunVO progress(long runId, WorkflowRunProgressCommand command) {
            run.applyProgress(new WorkflowRunProgress(
                    WorkflowRunStatus.parse(command.status()),
                    command.currentNodeId(),
                    command.inputTokens() == null ? 0L : command.inputTokens(),
                    command.outputTokens() == null ? 0L : command.outputTokens()), Instant.now());
            return WorkflowRunVO.from(run);
        }

        @Override
        public void deleteRun(long runId) {
        }

        @Override
        public boolean hasUnfinishedByWorkspace(long workspaceId) {
            return false;
        }

        @Override
        public void detachWorkspace(long workspaceId) {
        }

        @Override
        public void cancelUnfinishedNodes(long runId) {
        }

        @Override
        public int interruptUnfinished() {
            return 0;
        }

        synchronized WorkflowNodeRunVO findNode(long nodeRunId) {
            return WorkflowNodeRunVO.from(nodes.get(nodeRunId));
        }
    }
}
