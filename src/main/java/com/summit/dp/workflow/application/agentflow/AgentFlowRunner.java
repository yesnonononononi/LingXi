package com.summit.dp.workflow.application.agentflow;

import cn.hutool.core.util.IdUtil;
import com.summit.core.runtime.loop.ExecutionControl;
import com.summit.dp.agentflow.application.command.WorkflowNodeRunCommand;
import com.summit.dp.agentflow.application.command.WorkflowRunCreateCommand;
import com.summit.dp.agentflow.application.command.WorkflowRunProgressCommand;
import com.summit.dp.agentflow.application.service.WorkflowRunService;
import com.summit.dp.agentflow.application.vo.WorkflowNodeRunVO;
import com.summit.dp.agentflow.application.vo.WorkflowRunVO;
import com.summit.dp.agentflow.domain.model.WorkflowNodeRunStatus;
import com.summit.dp.agentflow.domain.model.WorkflowRunStatus;
import com.summit.dp.session.domain.repo.SessionRepository;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.workflow.infrastructure.agentflow.AgentFlowEventPublisher;
import com.summit.dp.workflow.infrastructure.agentflow.AgentFlowNodeExecutor;
import com.summit.dp.workflow.infrastructure.agentflow.AgentFlowNodeResult;
import com.summit.dp.workflow.infrastructure.agentflow.ReadOnlyReviewJudge;
import com.summit.dp.workflow.infrastructure.agentflow.ReviewRequest;
import com.summit.dp.workflow.infrastructure.agentflow.ReviewVerdict;
import com.summit.dp.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 工作流调度引擎：串行推进冻结节点，按成败分支跳转，走完或触顶即把运行收口。
 *
 * <p><b>它自己不是执行</b>：真正的模型对话在 {@link AgentFlowNodeExecutor} 里以节点为单位各跑一条
 * 独立子执行，本类只做三件事 —— 决定下一个跑谁、把每步结论落库、把实时事件推出去。</p>
 *
 * <p><b>执行锁只借既有那一把</b>：整条运行用 {@link SessionExecutionRegistry#beginRoot} 占住会话，
 * 同一会话此刻不能同时有主对话或另一条工作流在跑；节点子执行不占根资格（委派子代理同理），
 * 因此运行期间不会被自己的节点挡住。</p>
 *
 * <p><b>模板与运行彻底解耦</b>：跑的每一步都是启动那一刻冻进 {@code workflow_node_runtime} 的副本，
 * 全程不回读模板 —— 用户边跑边改模板、删模板，都不影响已开始的运行。</p>
 *
 * <p><b>挂起只是同一次运行停一下</b>：节点触发命令审批时运行落 SUSPENDED，调度线程就地等那条执行
 * 被批准后跑完，再按同一节点的新结论继续 —— 不重启运行、不重建节点执行、也不重算执行次数。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AgentFlowRunner {

    /** 注入到下游节点输入里的产出摘要上限：够看清结论，不至于把上游长输出整篇灌进来。 */
    private static final int NOTE_CHARS = 1500;

    private final WorkflowRunService runs;
    private final AgentFlowNodeExecutor nodeExecutor;
    private final ReadOnlyReviewJudge judge;
    private final AgentFlowEventPublisher events;
    private final SessionExecutionRegistry registry;
    private final ExecutionControl control;
    private final SessionRepository sessions;

    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    /** 本进程里正在推进的运行：停止入口靠它找到取消目标与调度线程。 */
    private final Map<Long, AgentFlowRunDriver> drivers = new ConcurrentHashMap<>();

    /**
     * 触发一次运行：先冻结模板建实例，再异步推进。
     *
     * <p><b>先抢会话运行资格，再建实例</b>：顺序反了的话，被拒绝的一次触发会在库里留下一条
     * 永远不会有人推进的 PREPARED 实例。</p>
     *
     * @param workflowId 要运行的模板
     * @param command    运行归属（会话必填）
     * @return 刚建好、尚未开始推进的运行实例
     */
    public WorkflowRunVO start(long workflowId, AgentFlowStartCommand command) {
        if (command == null || command.sessionId() == null) {
            throw new ClientException("工作流运行必须归属一个会话");
        }
        long sessionId = command.sessionId();
        if (sessions.findById(sessionId).isEmpty()) {
            throw new ClientException("工作流运行归属的会话不存在: " + sessionId);
        }
        String executionId = String.valueOf(IdUtil.getSnowflakeNextId());
        registry.beginRoot(sessionId, executionId);
        WorkflowRunVO run;
        try {
            run = runs.create(new WorkflowRunCreateCommand(workflowId, sessionId, command.turnId()));
        } catch (RuntimeException error) {
            registry.finishRoot(sessionId, executionId);
            throw error;
        }
        sessions.markWorkflowSource(sessionId);
        AgentFlowRunDriver driver = new AgentFlowRunDriver(run.id());
        drivers.put(run.id(), driver);
        try {
            executor.execute(() -> drive(run, executionId, driver));
        } catch (RuntimeException error) {
            drivers.remove(run.id(), driver);
            registry.finishRoot(sessionId, executionId);
            throw error;
        }
        return run;
    }

    /**
     * 停止一条运行：运行态与未完成节点收成 CANCELLED。
     *
     * <p>有驱动线程时只发停止意图并取消当前节点执行，收口由调度线程自己落库 —— 两个线程各写一次
     * 同一行会把版本与终态写乱。没有驱动线程（进程重启后遗留的实例）只能在这里直接收口。</p>
     *
     * @param runId 运行实例标识
     */
    public void stop(long runId) {
        WorkflowRunVO run = runs.findRun(runId);
        if (WorkflowRunStatus.parse(run.status()).isTerminal()) {
            return;
        }
        AgentFlowRunDriver driver = drivers.get(runId);
        if (driver == null) {
            runs.cancelUnfinishedNodes(runId);
            close(run, WorkflowRunStatus.CANCELLED, "用户停止运行", null, null);
            return;
        }
        String nodeExecutionId = driver.requestStop();
        if (nodeExecutionId != null) {
            cancelNodeExecution(nodeExecutionId);
        }
    }

    /**
     * 用户对裁判故障拍板：把选择递给正等在这一步的调度线程。
     *
     * <p>没有等着的运行（已结束、或按钮点慢了）明确拒绝 —— 静默吞掉会让用户以为选择生效了。</p>
     *
     * @param runId    运行实例标识
     * @param decision 用户的选择
     */
    public void decideJudgeFault(long runId, AgentFlowJudgeDecision decision) {
        AgentFlowRunDriver driver = drivers.get(runId);
        if (driver == null) {
            throw new ClientException("该运行当前没有等待抉择的只读审查故障: " + runId);
        }
        driver.decide(decision);
    }

    /**
     * 取消当前节点执行。
     *
     * <p>节点刚好自己跑完的那一瞬，执行已进终态、调度线程还没清除取消目标；
     * 这时取消也只会被拒，结果已由调度线程自己收走，因此拒绝就是正常情况。</p>
     */
    private void cancelNodeExecution(String nodeExecutionId) {
        try {
            control.cancel(nodeExecutionId);
        } catch (IllegalStateException alreadySettled) {
            log.info("节点执行已自行收尾，无需再取消: executionId={}, reason={}",
                    nodeExecutionId, alreadySettled.getMessage());
        }
    }

    /**
     * 推进一条运行直到收口。
     *
     * <p>整个方法不抛异常：任何一个环节失败都要把运行推到终态，否则界面上会留下一条永远转圈的实例。</p>
     */
    private void drive(WorkflowRunVO run, String executionId, AgentFlowRunDriver driver) {
        long sessionId = run.sessionId();
        try {
            AgentFlowGraph graph = AgentFlowGraph.of(runs.listNodeRuns(run.id()));
            WorkflowNodeRunVO current = graph.requireEntry(run.entryNodeId());
            WorkflowRunVO started = runs.progress(run.id(), new WorkflowRunProgressCommand(
                    WorkflowRunStatus.RUNNING.name(), current.id(), null, null));
            events.runStarted(sessionId, started);
            long inputTokens = 0;
            long outputTokens = 0;
            int steps = 0;
            String upstreamNote = null;
            while (true) {
                if (driver.stopRequested()) {
                    close(run, WorkflowRunStatus.CANCELLED, "用户停止运行", inputTokens, outputTokens);
                    return;
                }
                WorkflowNodeRunVO running = runs.updateNodeRun(current.id(), new WorkflowNodeRunCommand(
                        WorkflowNodeRunStatus.RUNNING.name(), null, null, 0L, 0L, null));
                events.nodeStarted(sessionId, running);

                long nodeRunId = running.id();
                AgentFlowNodeResult result = nodeExecutor.execute(run, running,
                        nodeInput(running, upstreamNote, steps), handle -> {
                            if (!driver.nodeExecution(handle.executionId())) {
                                cancelNodeExecution(handle.executionId());
                                return false;
                            }
                            WorkflowNodeRunVO bound = runs.bindNodeSubSession(nodeRunId, handle.subSessionId());
                            events.nodeStarted(sessionId, bound);
                            return true;
                        });
                if (result.suspended()) {
                    long stepInputTokens = inputTokens;
                    long stepOutputTokens = outputTokens;
                    running = suspendNode(run, running, stepInputTokens, stepOutputTokens);
                    AtomicReference<WorkflowNodeRunVO> currentNode = new AtomicReference<>(running);
                    result = nodeExecutor.awaitTerminal(result,
                            () -> currentNode.set(resumeNode(run, currentNode.get(), stepInputTokens, stepOutputTokens)),
                            () -> currentNode.set(suspendNode(run, currentNode.get(), stepInputTokens, stepOutputTokens)));
                    running = currentNode.get();
                }
                driver.clearNodeExecution();

                if (result.cancelled()) {
                    finishWithNodeOutcome(run, new NodeClose(running, WorkflowNodeRunStatus.CANCELLED,
                            WorkflowRunStatus.CANCELLED, result.errMsg(), "节点执行被取消"),
                            result, new RunCounters(inputTokens, outputTokens));
                    return;
                }

                boolean passed = result.completed();
                String errMsg = result.errMsg();
                if (passed && running.nextIdIfFail() != null) {
                    if (driver.stopRequested()) {
                        finishWithNodeOutcome(run, new NodeClose(running, WorkflowNodeRunStatus.CANCELLED,
                                WorkflowRunStatus.CANCELLED, "用户停止运行", "用户停止运行"),
                                result, new RunCounters(inputTokens, outputTokens));
                        return;
                    }
                    // 配了失败分支才判「真的做成了没有」：没配失败分支的节点，跑完即通过。
                    int judgeAttempt = 1;
                    ReviewVerdict verdict = runJudge(sessionId, graph, running, result, judgeAttempt);
                    while (verdict.judgeFault()) {
                        // 裁判故障 ≠ 节点业务失败：不往失败分支送（已做好的节点退回重写只会越修越坏），
                        // 也不放行成通过，而是停在当前节点把去向交给用户拍板。
                        CompletableFuture<AgentFlowJudgeDecision> waiting = driver.expectDecision();
                        if (driver.stopRequested()) {
                            finishWithNodeOutcome(run, new NodeClose(running, WorkflowNodeRunStatus.CANCELLED,
                                    WorkflowRunStatus.CANCELLED, "用户停止运行", "用户停止运行"),
                                    result, new RunCounters(inputTokens, outputTokens));
                            return;
                        }
                        running = runs.updateNodeRun(running.id(), new WorkflowNodeRunCommand(
                                WorkflowNodeRunStatus.AWAITING_JUDGE_DECISION.name(), result.output(),
                                judgeFaultText(verdict), result.inputTokens(), result.outputTokens(),
                                result.durationMs()));
                        events.nodeSuspended(sessionId, running);
                        events.runSuspended(sessionId, runs.progress(run.id(), new WorkflowRunProgressCommand(
                                WorkflowRunStatus.SUSPENDED.name(), running.id(), inputTokens, outputTokens)));
                        AgentFlowJudgeDecision decision = waiting.join();
                        if (decision == null || decision == AgentFlowJudgeDecision.TERMINATE) {
                            // 空抉择=等抉择时用户点了停止；终止则是用户拍下的「别再跑了」。
                            boolean stopped = decision == null;
                            String reason = stopped ? "用户停止运行" : "用户终止运行：" + judgeFaultText(verdict);
                            WorkflowNodeRunStatus nodeStatus = stopped
                                    ? WorkflowNodeRunStatus.CANCELLED : WorkflowNodeRunStatus.FAILED;
                            WorkflowRunStatus runStatus = stopped
                                    ? WorkflowRunStatus.CANCELLED : WorkflowRunStatus.FAILED;
                            finishWithNodeOutcome(run, new NodeClose(running, nodeStatus, runStatus, reason, reason),
                                    result, new RunCounters(inputTokens, outputTokens));
                            return;
                        }
                        if (decision == AgentFlowJudgeDecision.RETRY_JUDGE) {
                            if (driver.stopRequested()) {
                                finishWithNodeOutcome(run, new NodeClose(running, WorkflowNodeRunStatus.CANCELLED,
                                        WorkflowRunStatus.CANCELLED, "用户停止运行", "用户停止运行"),
                                        result, new RunCounters(inputTokens, outputTokens));
                                return;
                            }
                            running = resumeNode(run, running, inputTokens, outputTokens);
                            judgeAttempt++;
                            verdict = runJudge(sessionId, graph, running, result, judgeAttempt);
                            continue;
                        }
                        verdict = decision == AgentFlowJudgeDecision.CONTINUE_SUCCESS
                                ? ReviewVerdict.ok() : ReviewVerdict.failed(verdict.reason());
                    }
                    passed = verdict.passed();
                    errMsg = passed ? null : verdict.reason();
                }

                WorkflowNodeRunVO finished = writeOutcome(running,
                        passed ? WorkflowNodeRunStatus.SUCCEEDED : WorkflowNodeRunStatus.FAILED, result, errMsg);
                events.nodeFinished(sessionId, finished);
                graph = graph.refresh(finished);
                inputTokens += result.inputTokens();
                outputTokens += result.outputTokens();
                steps++;

                if (driver.stopRequested()) {
                    close(run, WorkflowRunStatus.CANCELLED, "用户停止运行", inputTokens, outputTokens);
                    return;
                }
                AgentFlowRoute route = AgentFlowRouter.next(graph, finished, passed, steps);
                if (route.finished()) {
                    close(run, route.terminal(), route.reason(), inputTokens, outputTokens);
                    return;
                }
                events.edgeRouted(sessionId, run.id(), finished, route.next(), passed);
                runs.progress(run.id(), new WorkflowRunProgressCommand(
                        WorkflowRunStatus.RUNNING.name(), route.next().id(), inputTokens, outputTokens));
                upstreamNote = passed ? successNote(finished) : failureNote(finished, errMsg);
                current = route.next();
            }
        } catch (RuntimeException error) {
            log.error("工作流运行异常收口: runId={}, workflowId={}", run.id(), run.workflowId(), error);
            closeQuietly(run, error);
        } finally {
            drivers.remove(run.id(), driver);
            registry.finishRoot(sessionId, executionId);
        }
    }

    /** 执行一次只读审查并推送开始/结束实时事件，便于界面呈现裁判过程与耗时。 */
    private ReviewVerdict runJudge(long sessionId, AgentFlowGraph graph, WorkflowNodeRunVO node,
                                   AgentFlowNodeResult result, int attempt) {
        events.judgeStarted(sessionId, node, attempt);
        long startedAt = System.currentTimeMillis();
        ReviewVerdict verdict = judge.judge(reviewRequest(graph, node, result));
        long durationMs = Math.max(0L, System.currentTimeMillis() - startedAt);
        events.judgeFinished(sessionId, node, attempt, verdict, durationMs);
        return verdict;
    }

    /** 把当前节点收口并直接关闭整条运行（用于取消与裁判故障终止，保留已产生用量）。 */
    private void finishWithNodeOutcome(WorkflowRunVO run, NodeClose close,
                                       AgentFlowNodeResult result, RunCounters counters) {
        events.nodeFinished(run.sessionId(), writeOutcome(close.running(), close.nodeStatus(), result, close.nodeErrMsg()));
        close(run, close.runStatus(), close.runReason(),
                counters.inputTokens() + result.inputTokens(), counters.outputTokens() + result.outputTokens());
    }

    private record RunCounters(long inputTokens, long outputTokens) {
    }

    private record NodeClose(WorkflowNodeRunVO running, WorkflowNodeRunStatus nodeStatus,
                             WorkflowRunStatus runStatus, String nodeErrMsg, String runReason) {
    }

    /** 把一次执行的实测结论写进节点实例。 */
    private WorkflowNodeRunVO writeOutcome(WorkflowNodeRunVO node, WorkflowNodeRunStatus status,
                                           AgentFlowNodeResult result, String errMsg) {
        return runs.updateNodeRun(node.id(), new WorkflowNodeRunCommand(status.name(), result.output(), errMsg,
                result.inputTokens(), result.outputTokens(), result.durationMs()));
    }

    /** 挂起：节点与运行同步落 SUSPENDED 并发出挂起事件。 */
    private WorkflowNodeRunVO suspendNode(WorkflowRunVO run, WorkflowNodeRunVO node,
                                          long inputTokens, long outputTokens) {
        WorkflowNodeRunVO suspended = runs.updateNodeRun(node.id(), new WorkflowNodeRunCommand(
                WorkflowNodeRunStatus.SUSPENDED.name(), null, null, 0L, 0L, null));
        events.nodeSuspended(node.sessionId(), suspended);
        events.runSuspended(node.sessionId(), runs.progress(run.id(), new WorkflowRunProgressCommand(
                WorkflowRunStatus.SUSPENDED.name(), suspended.id(), inputTokens, outputTokens)));
        return suspended;
    }

    /** 挂起后接着走：节点与运行写回执行中并发出续跑事件，界面才不会一直停在挂起。 */
    private WorkflowNodeRunVO resumeNode(WorkflowRunVO run, WorkflowNodeRunVO node,
                                         long inputTokens, long outputTokens) {
        WorkflowNodeRunVO resumed = runs.updateNodeRun(node.id(), new WorkflowNodeRunCommand(
                WorkflowNodeRunStatus.RUNNING.name(), null, null, 0L, 0L, null));
        events.nodeResumed(node.sessionId(), resumed);
        events.runResumed(node.sessionId(), runs.progress(run.id(), new WorkflowRunProgressCommand(
                WorkflowRunStatus.RUNNING.name(), resumed.id(), inputTokens, outputTokens)));
        return resumed;
    }

    /** 裁判故障在界面与节点上统一口径，用户拍板时看到的也是这一句。 */
    private static String judgeFaultText(ReviewVerdict verdict) {
        return "只读审查故障: " + verdict.reason();
    }

    /** 异常路径的收口：收口本身再失败只能记日志，不能再抛出去掩盖原始异常。 */
    private void closeQuietly(WorkflowRunVO run, RuntimeException cause) {
        try {
            close(run, WorkflowRunStatus.FAILED, "运行异常收口: " + cause.getMessage(), null, null);
        } catch (RuntimeException closeFailure) {
            log.error("工作流运行异常收口也失败: runId={}", run.id(), closeFailure);
        }
    }

    private void close(WorkflowRunVO run, WorkflowRunStatus status, String reason,
                       Long inputTokens, Long outputTokens) {
        if (reason != null) {
            log.info("工作流运行收口: runId={}, status={}, reason={}", run.id(), status, reason);
        }
        WorkflowRunVO finished = runs.progress(run.id(),
                new WorkflowRunProgressCommand(status.name(), null, inputTokens, outputTokens));
        events.runFinished(run.sessionId(), finished, reason);
    }

    /**
     * 节点输入正文：本节点任务 + 上游事实 + 已走步数。
     *
     * <p>上游只给摘要不给全量历史：节点之间靠这份显式事实接力，聊天历史彼此隔离，
     * 否则回环一次就把两轮的上下文叠成四轮。</p>
     */
    private String nodeInput(WorkflowNodeRunVO node, String upstreamNote, int steps) {
        StringBuilder text = new StringBuilder();
        if (upstreamNote != null && !upstreamNote.isBlank()) {
            text.append(upstreamNote).append("\n\n");
        }
        text.append(node.task());
        text.append("\n\n【运行上下文】这是工作流节点执行，本次运行已走 ").append(steps)
                .append(" 步；工作区与权限档位继承自所属会话。");
        return text.toString();
    }

    private static String successNote(WorkflowNodeRunVO node) {
        return "【上游节点产出】节点「" + node.title() + "」已通过\n" + excerpt(node.output());
    }

    private static String failureNote(WorkflowNodeRunVO node, String errMsg) {
        StringBuilder note = new StringBuilder();
        note.append("[RETRY FROM FAILURE] 节点「").append(node.title()).append("」未通过\n失败原因：")
                .append(excerpt(errMsg));
        if (node.output() != null && !node.output().isBlank()) {
            note.append("\n该节点关键产出：").append(excerpt(node.output()));
        }
        return note.toString();
    }

    private ReviewRequest reviewRequest(AgentFlowGraph graph, WorkflowNodeRunVO node, AgentFlowNodeResult result) {
        return new ReviewRequest(
                node.title() + "\n" + node.task(),
                branchHint(graph, node),
                result.output(),
                result.evidenceSummary(),
                result.modelId());
    }

    private String branchHint(AgentFlowGraph graph, WorkflowNodeRunVO node) {
        return "通过则进入：" + describe(graph.findByTemplateId(node.nextIdIfSuccess()))
                + "；不通过则进入：" + describe(graph.findByTemplateId(node.nextIdIfFail()));
    }

    private static String describe(WorkflowNodeRunVO node) {
        return node == null ? "（无后继节点，运行就此收口）" : "「" + node.title() + "」" + node.task();
    }

    private static String excerpt(String value) {
        if (value == null || value.isBlank()) {
            return "（无）";
        }
        String text = value.strip();
        return text.length() <= NOTE_CHARS ? text : text.substring(0, NOTE_CHARS) + "…";
    }

    /** 关闭时停掉运行线程池，避免非托管场景下的线程泄漏。 */
    @PreDestroy
    public void close() {
        executor.shutdownNow();
    }
}
