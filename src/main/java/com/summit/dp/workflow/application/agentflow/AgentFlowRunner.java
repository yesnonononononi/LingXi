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
import com.summit.dp.agentflow.domain.model.WorkflowRequirement;
import com.summit.dp.agentflow.domain.model.WorkflowRunStatus;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.workflow.infrastructure.agentflow.AgentFlowEventPublisher;
import com.summit.dp.workflow.infrastructure.agentflow.AgentFlowNodeExecutionHandle;
import com.summit.dp.workflow.infrastructure.agentflow.AgentFlowNodeExecutor;
import com.summit.dp.workflow.infrastructure.agentflow.AgentFlowNodeResult;
import com.summit.dp.workflow.infrastructure.agentflow.ReadOnlyReviewJudge;
import com.summit.dp.workflow.infrastructure.agentflow.ReviewVerdict;
import com.summit.dp.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import com.summit.dp.workspace.application.service.WorkspaceService;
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
 * 独立子执行，本类只做三件事 —— 决定下一个跑谁、把每步结论落库、把实时事件推出去。给节点与裁判
 * 的正文怎么拼由 {@link AgentFlowPromptComposer} 负责，本类只把事实交给它。</p>
 *
 * <p><b>运行按自己的标识占槽位</b>：整条运行用 {@link SessionExecutionRegistry#beginRoot} 按
 * {@code run.id} 占位，不碰任何聊天会话 —— 运行期间用户仍可在任意会话里正常对话，
 * 同一工作区也能同时跑多条运行。节点子执行不占根资格（委派子代理同理），因此不会被自己的节点挡住。</p>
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

    /** 用户停止的收口口径：节点与运行写同一句，界面与日志才不各说各话。 */
    private static final String STOP_REASON = "用户停止运行";

    /** 节点执行自己被取消时的运行侧收口原因。 */
    private static final String NODE_CANCELLED_REASON = "节点执行被取消";

    /** 用户在裁判故障时终止运行的原因前缀，后接裁判给出的故障事实。 */
    private static final String TERMINATE_REASON_PREFIX = "用户终止运行：";

    private final WorkflowRunService runs;
    private final AgentFlowNodeExecutor nodeExecutor;
    private final ReadOnlyReviewJudge judge;
    private final AgentFlowEventPublisher events;
    private final SessionExecutionRegistry registry;
    private final ExecutionControl control;
    private final WorkspaceService workspaceService;

    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    /** 本进程里正在推进的运行：停止入口靠它找到取消目标与调度线程。 */
    private final Map<Long, AgentFlowRunDriver> drivers = new ConcurrentHashMap<>();

    /**
     * 触发一次运行：先冻结模板建实例，再异步推进。
     *
     * <p><b>运行占自己的槽位，不占任何聊天会话</b>：互斥键是刚建出的 {@code run.id}，
     * 与用户在聊天会话里的对话零锁冲突。</p>
     *
     * @param workflowId 要运行的模板
     * @param command    运行入口参数（目标工作区与本次需求描述）
     * @return 刚建好、尚未开始推进的运行实例
     */
    public WorkflowRunVO start(long workflowId, AgentFlowStartCommand command) {
        // 需求与目标工作区都要在建实例之前校验：注定跑不起来的运行不该先冻结下来。
        WorkflowRequirement requirement = requireRequirement(command);
        Long workspaceId = command.workspaceId();
        if (workspaceId != null) {
            // 工作区不存在时 findById 直接抛出。
            workspaceService.findById(workspaceId);
        }
        WorkflowRunVO run = runs.create(new WorkflowRunCreateCommand(workflowId, workspaceId, requirement));
        String executionId = String.valueOf(IdUtil.getSnowflakeNextId());
        AgentFlowRunDriver driver = new AgentFlowRunDriver(run.id());
        drivers.put(run.id(), driver);
        try {
            registry.beginRoot(run.id(), executionId);
            executor.execute(() -> drive(run, executionId, driver));
        } catch (RuntimeException error) {
            // 交接给驱动线程之前的任何失败：先放掉登记，再把这条已冻结的运行收成 FAILED，
            // 不留下一条没人推进、界面上永远转圈的实例。
            drivers.remove(run.id(), driver);
            registry.finishRoot(run.id(), executionId);
            closeOnFailure(run, "运行未能启动", error);
            throw error;
        }
        return run;
    }

    /** 需求描述是启动的前置条件：缺失或空白一律拒，不先建一条没有目标的运行。 */
    private static WorkflowRequirement requireRequirement(AgentFlowStartCommand command) {
        if (command == null || command.requirement() == null) {
            throw new ClientException("需求描述不能为空");
        }
        return command.requirement().toRequirement();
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
            writeRunStatus(run, WorkflowRunStatus.CANCELLED, STOP_REASON, null, null);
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
     *
     * <p>循环体只留主干：停一下就跑一个节点、判成败、按去向跳转或收口；挂起等待、裁判故障拍板
     * 各自由下面的私有方法收着，读到这里不必再钻进它们的分支。</p>
     */
    private void drive(WorkflowRunVO run, String executionId, AgentFlowRunDriver driver) {
        long runId = run.id();
        try {
            AgentFlowGraph graph = AgentFlowGraph.of(runs.listNodeRuns(runId));
            WorkflowNodeRunVO current = graph.requireEntry(run.entryNodeId());
            events.runStarted(runId, runs.progress(runId, new WorkflowRunProgressCommand(
                    WorkflowRunStatus.RUNNING.name(), current.id(), null, null)));
            RunProgress progress = RunProgress.ZERO;
            String upstreamNote = null;
            while (true) {
                if (driver.stopRequested()) {
                    finishRun(run, WorkflowRunStatus.CANCELLED, STOP_REASON, progress);
                    return;
                }
                RunStep step = new RunStep(run, graph, driver, progress);
                NodeOutcome outcome = runNode(step, current, upstreamNote);
                current = outcome.node();

                if (outcome.result().cancelled()) {
                    finishWithNodeOutcome(step, outcome,
                            RunClosure.nodeCancelled(outcome.node(), outcome.result().errMsg()));
                    return;
                }
                boolean passed = outcome.result().completed();
                String errMsg = outcome.result().errMsg();
                if (passed && current.nextIdIfFail() != null) {
                    JudgeOutcome verdict = resolveVerdict(step, current, outcome.result());
                    if (verdict.closed()) {
                        finishWithNodeOutcome(step, outcome, verdict.closure());
                        return;
                    }
                    passed = verdict.verdict().passed();
                    errMsg = passed ? null : verdict.verdict().reason();
                }

                WorkflowNodeRunVO finished = writeOutcome(current,
                        passed ? WorkflowNodeRunStatus.SUCCEEDED : WorkflowNodeRunStatus.FAILED,
                        outcome.result(), errMsg);
                events.nodeFinished(runId, finished);
                graph = graph.refresh(finished);
                progress = progress.plus(outcome.result());

                if (driver.stopRequested()) {
                    finishRun(run, WorkflowRunStatus.CANCELLED, STOP_REASON, progress);
                    return;
                }
                AgentFlowRoute route = AgentFlowRouter.next(graph, finished, passed, progress.steps());
                if (route.finished()) {
                    finishRun(run, route.terminal(), route.reason(), progress);
                    return;
                }
                events.edgeRouted(runId, finished, route.next(), passed);
                runs.progress(runId, new WorkflowRunProgressCommand(WorkflowRunStatus.RUNNING.name(),
                        route.next().id(), progress.inputTokens(), progress.outputTokens()));
                upstreamNote = passed ? AgentFlowPromptComposer.successNote(finished)
                        : AgentFlowPromptComposer.failureNote(finished, errMsg);
                current = route.next();
            }
        } catch (RuntimeException error) {
            log.error("工作流运行异常收口: runId={}, workflowId={}", runId, run.workflowId(), error);
            closeOnFailure(run, "运行异常收口", error);
        } finally {
            drivers.remove(runId, driver);
            registry.finishRoot(runId, executionId);
        }
    }

    /**
     * 跑一个节点直到它给出结论。
     *
     * <p>节点碰到命令审批会挂起，那次执行还没结束：就地等它进终态（见
     * {@link #awaitSuspendedTerminal}），结论与最新节点快照一起交回，调度循环不必自己管挂起状态。</p>
     */
    private NodeOutcome runNode(RunStep step, WorkflowNodeRunVO node, String upstreamNote) {
        WorkflowRunVO run = step.run();
        WorkflowNodeRunVO running = runs.updateNodeRun(node.id(), new WorkflowNodeRunCommand(
                WorkflowNodeRunStatus.RUNNING.name(), null, null, 0L, 0L, null));
        events.nodeStarted(run.id(), running);
        AgentFlowNodeResult result = nodeExecutor.execute(run, running,
                AgentFlowPromptComposer.nodeInput(running, upstreamNote, step.progress().steps(), run.requirement()),
                handle -> bindNodeExecution(step, running, handle));
        if (result.suspended()) {
            return awaitSuspendedTerminal(step, running, result);
        }
        step.driver().clearNodeExecution();
        return new NodeOutcome(result, running);
    }

    /**
     * 节点执行建立后的登记。
     *
     * @return {@code true} 表示可以继续执行；{@code false} 表示登记前已收到停止意图，这条执行已被取消
     */
    private boolean bindNodeExecution(RunStep step, WorkflowNodeRunVO node, AgentFlowNodeExecutionHandle handle) {
        if (!step.driver().nodeExecution(handle.executionId())) {
            cancelNodeExecution(handle.executionId());
            return false;
        }
        WorkflowNodeRunVO bound = runs.bindNodeSubSession(node.id(), handle.subSessionId());
        events.nodeStarted(step.run().id(), bound);
        return true;
    }

    /** 挂起（等人工审批）后等这次执行真正进终态：期间挂起↔续跑就地落库并推送，界面不会一直停在挂起。 */
    private NodeOutcome awaitSuspendedTerminal(RunStep step, WorkflowNodeRunVO running,
                                               AgentFlowNodeResult suspended) {
        WorkflowRunVO run = step.run();
        RunProgress progress = step.progress();
        AtomicReference<WorkflowNodeRunVO> latest = new AtomicReference<>(suspendNode(run, running, progress));
        AgentFlowNodeResult terminal = nodeExecutor.awaitTerminal(suspended,
                () -> latest.set(resumeNode(run, latest.get(), progress)),
                () -> latest.set(suspendNode(run, latest.get(), progress)));
        step.driver().clearNodeExecution();
        return new NodeOutcome(terminal, latest.get());
    }

    /**
     * 配了失败分支的节点跑完之后的推荐去向。
     *
     * <p>裁判自己没判成时，既不走失败分支（已做好的节点退回重写只会越修越坏），也不放行成通过，
     * 而是停在当前节点把去向交给用户拍板；用户在等待期间点停止或终止，整条运行就在这一步收口。</p>
     */
    private JudgeOutcome resolveVerdict(RunStep step, WorkflowNodeRunVO node, AgentFlowNodeResult result) {
        int attempt = 1;
        ReviewVerdict verdict = runJudge(step, node, result, attempt);
        while (verdict.judgeFault()) {
            CompletableFuture<AgentFlowJudgeDecision> waiting = step.driver().expectDecision();
            if (step.driver().stopRequested()) {
                return JudgeOutcome.closed(RunClosure.stopped(node));
            }
            node = markAwaitingDecision(step, node, result, verdict);
            AgentFlowJudgeDecision decision = waiting.join();
            if (decision == null) {
                // 空抉择=等抉择时用户点了停止：唤醒方递进来的就是它。
                return JudgeOutcome.closed(RunClosure.stopped(node));
            }
            if (decision == AgentFlowJudgeDecision.TERMINATE) {
                return JudgeOutcome.closed(RunClosure.terminated(node,
                        TERMINATE_REASON_PREFIX + judgeFaultText(verdict)));
            }
            if (decision == AgentFlowJudgeDecision.RETRY_JUDGE) {
                if (step.driver().stopRequested()) {
                    return JudgeOutcome.closed(RunClosure.stopped(node));
                }
                node = resumeNode(step.run(), node, step.progress());
                verdict = runJudge(step, node, result, ++attempt);
                continue;
            }
            verdict = decision == AgentFlowJudgeDecision.CONTINUE_SUCCESS
                    ? ReviewVerdict.ok() : ReviewVerdict.failed(verdict.reason());
        }
        return JudgeOutcome.decided(verdict);
    }

    /** 裁判故障：节点落「等裁判抉择」、运行落 SUSPENDED，两边状态与事件都落下去后界面才亮出选项。 */
    private WorkflowNodeRunVO markAwaitingDecision(RunStep step, WorkflowNodeRunVO node,
                                                   AgentFlowNodeResult result, ReviewVerdict verdict) {
        WorkflowRunVO run = step.run();
        RunProgress progress = step.progress();
        WorkflowNodeRunVO awaiting = runs.updateNodeRun(node.id(), new WorkflowNodeRunCommand(
                WorkflowNodeRunStatus.AWAITING_JUDGE_DECISION.name(), result.output(), judgeFaultText(verdict),
                result.inputTokens(), result.outputTokens(), result.durationMs()));
        events.nodeSuspended(run.id(), awaiting);
        events.runSuspended(run.id(), runs.progress(run.id(), new WorkflowRunProgressCommand(
                WorkflowRunStatus.SUSPENDED.name(), awaiting.id(), progress.inputTokens(), progress.outputTokens())));
        return awaiting;
    }

    /** 执行一次只读审查并推送开始/结束实时事件，便于界面呈现裁判过程与耗时。 */
    private ReviewVerdict runJudge(RunStep step, WorkflowNodeRunVO node, AgentFlowNodeResult result, int attempt) {
        WorkflowRunVO run = step.run();
        events.judgeStarted(run.id(), node, attempt);
        long startedAt = System.currentTimeMillis();
        ReviewVerdict verdict = judge.judge(
                AgentFlowPromptComposer.reviewRequest(step.graph(), node, result, run.requirement()));
        long durationMs = Math.max(0L, System.currentTimeMillis() - startedAt);
        events.judgeFinished(run.id(), node, attempt, verdict, durationMs);
        return verdict;
    }

    /** 按收口口径把当前节点落结论，并直接关闭整条运行（用于取消与裁判故障终止，保留已产生用量）。 */
    private void finishWithNodeOutcome(RunStep step, NodeOutcome outcome, RunClosure closure) {
        events.nodeFinished(step.run().id(),
                writeOutcome(closure.node(), closure.nodeStatus(), outcome.result(), closure.nodeErrMsg()));
        finishRun(step.run(), closure.runStatus(), closure.runReason(), step.progress().plus(outcome.result()));
    }

    /** 把一次执行的实测结论写进节点实例。 */
    private WorkflowNodeRunVO writeOutcome(WorkflowNodeRunVO node, WorkflowNodeRunStatus status,
                                           AgentFlowNodeResult result, String errMsg) {
        return runs.updateNodeRun(node.id(), new WorkflowNodeRunCommand(status.name(), result.output(), errMsg,
                result.inputTokens(), result.outputTokens(), result.durationMs()));
    }

    /** 挂起：节点与运行同步落 SUSPENDED 并发出挂起事件。 */
    private WorkflowNodeRunVO suspendNode(WorkflowRunVO run, WorkflowNodeRunVO node, RunProgress progress) {
        WorkflowNodeRunVO suspended = runs.updateNodeRun(node.id(), new WorkflowNodeRunCommand(
                WorkflowNodeRunStatus.SUSPENDED.name(), null, null, 0L, 0L, null));
        events.nodeSuspended(run.id(), suspended);
        events.runSuspended(run.id(), runs.progress(run.id(), new WorkflowRunProgressCommand(
                WorkflowRunStatus.SUSPENDED.name(), suspended.id(), progress.inputTokens(), progress.outputTokens())));
        return suspended;
    }

    /** 挂起后接着走：节点与运行写回执行中并发出续跑事件，界面才不会一直停在挂起。 */
    private WorkflowNodeRunVO resumeNode(WorkflowRunVO run, WorkflowNodeRunVO node, RunProgress progress) {
        WorkflowNodeRunVO resumed = runs.updateNodeRun(node.id(), new WorkflowNodeRunCommand(
                WorkflowNodeRunStatus.RUNNING.name(), null, null, 0L, 0L, null));
        events.nodeResumed(run.id(), resumed);
        events.runResumed(run.id(), runs.progress(run.id(), new WorkflowRunProgressCommand(
                WorkflowRunStatus.RUNNING.name(), resumed.id(), progress.inputTokens(), progress.outputTokens())));
        return resumed;
    }

    /** 裁判故障在界面与节点上统一口径，用户拍板时看到的也是这一句。 */
    private static String judgeFaultText(ReviewVerdict verdict) {
        return "只读审查故障: " + verdict.reason();
    }

    /** 异常路径的收口：收口本身再失败只能记日志，不能再抛出去掩盖原始异常。 */
    private void closeOnFailure(WorkflowRunVO run, String summary, RuntimeException cause) {
        try {
            writeRunStatus(run, WorkflowRunStatus.FAILED, summary + ": " + cause.getMessage(), null, null);
        } catch (RuntimeException closeFailure) {
            log.error("工作流运行异常收口也失败: runId={}", run.id(), closeFailure);
        }
    }

    /** 收口一条运行：按累计量推进运行态并推收口事件。 */
    private void finishRun(WorkflowRunVO run, WorkflowRunStatus status, String reason, RunProgress progress) {
        writeRunStatus(run, status, reason, progress.inputTokens(), progress.outputTokens());
    }

    /**
     * 运行状态写入的唯一出口：推进状态并推收口事件，界面与库不会各说各话。
     *
     * <p>用量传 {@code null} 表示不动运行行上已有的累计值（进程重启后遗留的运行在这里直接收口）。</p>
     */
    private void writeRunStatus(WorkflowRunVO run, WorkflowRunStatus status, String reason,
                                Long inputTokens, Long outputTokens) {
        if (reason != null) {
            log.info("工作流运行收口: runId={}, status={}, reason={}", run.id(), status, reason);
        }
        WorkflowRunVO finished = runs.progress(run.id(),
                new WorkflowRunProgressCommand(status.name(), null, inputTokens, outputTokens));
        events.runFinished(run.id(), finished, reason);
    }

    /** 运行累计量：已产生的用量与已走步数，每推进一步累加一次并替换原值。 */
    private record RunProgress(long inputTokens, long outputTokens, int steps) {

        private static final RunProgress ZERO = new RunProgress(0L, 0L, 0);

        RunProgress plus(AgentFlowNodeResult result) {
            return new RunProgress(inputTokens + result.inputTokens(), outputTokens + result.outputTokens(),
                    steps + 1);
        }
    }

    /**
     * 一步推进的循环状态：运行实例、当前冻结图、控制柄与累计量。
     *
     * <p>图与累计量每走一步都会变，所以每轮重新取一份快照交给下游方法，不必把四五个局部变量层层透传。</p>
     */
    private record RunStep(WorkflowRunVO run, AgentFlowGraph graph, AgentFlowRunDriver driver, RunProgress progress) {
    }

    /** 一个节点的实测结论与它最新的落库快照。 */
    private record NodeOutcome(AgentFlowNodeResult result, WorkflowNodeRunVO node) {
    }

    /** 收口口径：节点落什么状态、运行落什么状态、两边各写什么原因。 */
    private record RunClosure(WorkflowNodeRunVO node, WorkflowNodeRunStatus nodeStatus,
                              WorkflowRunStatus runStatus, String nodeErrMsg, String runReason) {

        /** 用户点了停止（含等裁判抉择期间）：节点与运行同收 CANCELLED。 */
        static RunClosure stopped(WorkflowNodeRunVO node) {
            return new RunClosure(node, WorkflowNodeRunStatus.CANCELLED, WorkflowRunStatus.CANCELLED,
                    STOP_REASON, STOP_REASON);
        }

        /** 节点执行自己被取消：节点与运行同收 CANCELLED，节点原因取执行自己给的那句。 */
        static RunClosure nodeCancelled(WorkflowNodeRunVO node, String nodeErrMsg) {
            return new RunClosure(node, WorkflowNodeRunStatus.CANCELLED, WorkflowRunStatus.CANCELLED,
                    nodeErrMsg, NODE_CANCELLED_REASON);
        }

        /** 用户在裁判故障时终止运行：节点与运行同收 FAILED。 */
        static RunClosure terminated(WorkflowNodeRunVO node, String reason) {
            return new RunClosure(node, WorkflowNodeRunStatus.FAILED, WorkflowRunStatus.FAILED, reason, reason);
        }
    }

    /** 裁判这一步的出路：一份可路由的结论，或者整条运行在这里收口的口径。 */
    private record JudgeOutcome(ReviewVerdict verdict, RunClosure closure) {

        static JudgeOutcome decided(ReviewVerdict verdict) {
            return new JudgeOutcome(verdict, null);
        }

        static JudgeOutcome closed(RunClosure closure) {
            return new JudgeOutcome(null, closure);
        }

        boolean closed() {
            return closure != null;
        }
    }

    /** 关闭时停掉运行线程池，避免非托管场景下的线程泄漏。 */
    @PreDestroy
    public void close() {
        executor.shutdownNow();
    }
}
