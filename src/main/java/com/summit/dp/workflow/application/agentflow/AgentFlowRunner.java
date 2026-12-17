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
import com.summit.dp.workflow.infrastructure.agentflow.AgentFlowNodeExecutor;
import com.summit.dp.workflow.infrastructure.agentflow.AgentFlowNodeResult;
import com.summit.dp.workflow.infrastructure.agentflow.ReadOnlyReviewJudge;
import com.summit.dp.workflow.infrastructure.agentflow.ReviewRequest;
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
 * 独立子执行，本类只做三件事 —— 决定下一个跑谁、把每步结论落库、把实时事件推出去。</p>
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

    /** 注入到下游节点输入里的产出摘要上限：够看清结论，不至于把上游长输出整篇灌进来。 */
    private static final int NOTE_CHARS = 1500;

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
        Long workspaceId = command == null ? null : command.workspaceId();
        if (workspaceId != null) {
            // 工作区不存在时 findById 直接抛出，不把注定跑不起来的运行冻结下去。
            workspaceService.findById(workspaceId);
        }
        // 需求同样先校验再冻结：缺目标的运行一旦落库就只能撤回，不如当场拒。
        WorkflowRequirement requirement = requireRequirement(command);
        WorkflowRunVO run = runs.create(new WorkflowRunCreateCommand(workflowId, workspaceId, requirement));
        String executionId = String.valueOf(IdUtil.getSnowflakeNextId());
        registry.beginRoot(run.id(), executionId);
        AgentFlowRunDriver driver = new AgentFlowRunDriver(run.id());
        drivers.put(run.id(), driver);
        try {
            executor.execute(() -> drive(run, executionId, driver));
        } catch (RuntimeException error) {
            drivers.remove(run.id(), driver);
            registry.finishRoot(run.id(), executionId);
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
        long runId = run.id();
        try {
            AgentFlowGraph graph = AgentFlowGraph.of(runs.listNodeRuns(runId));
            WorkflowNodeRunVO current = graph.requireEntry(run.entryNodeId());
            WorkflowRunVO started = runs.progress(runId, new WorkflowRunProgressCommand(
                    WorkflowRunStatus.RUNNING.name(), current.id(), null, null));
            events.runStarted(runId, started);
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
                events.nodeStarted(runId, running);

                long nodeRunId = running.id();
                AgentFlowNodeResult result = nodeExecutor.execute(run, running,
                        nodeInput(running, upstreamNote, steps, run.requirement()), handle -> {
                            if (!driver.nodeExecution(handle.executionId())) {
                                cancelNodeExecution(handle.executionId());
                                return false;
                            }
                            WorkflowNodeRunVO bound = runs.bindNodeSubSession(nodeRunId, handle.subSessionId());
                            events.nodeStarted(runId, bound);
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
                    ReviewVerdict verdict = runJudge(run, graph, running, result, judgeAttempt);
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
                        events.nodeSuspended(runId, running);
                        events.runSuspended(runId, runs.progress(runId, new WorkflowRunProgressCommand(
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
                            verdict = runJudge(run, graph, running, result, judgeAttempt);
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
                events.nodeFinished(runId, finished);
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
                events.edgeRouted(runId, finished, route.next(), passed);
                runs.progress(runId, new WorkflowRunProgressCommand(
                        WorkflowRunStatus.RUNNING.name(), route.next().id(), inputTokens, outputTokens));
                upstreamNote = passed ? successNote(finished) : failureNote(finished, errMsg);
                current = route.next();
            }
        } catch (RuntimeException error) {
            log.error("工作流运行异常收口: runId={}, workflowId={}", runId, run.workflowId(), error);
            closeQuietly(run, error);
        } finally {
            drivers.remove(runId, driver);
            registry.finishRoot(runId, executionId);
        }
    }

    /** 执行一次只读审查并推送开始/结束实时事件，便于界面呈现裁判过程与耗时。 */
    private ReviewVerdict runJudge(WorkflowRunVO run, AgentFlowGraph graph, WorkflowNodeRunVO node,
                                   AgentFlowNodeResult result, int attempt) {
        events.judgeStarted(run.id(), node, attempt);
        long startedAt = System.currentTimeMillis();
        ReviewVerdict verdict = judge.judge(reviewRequest(graph, node, result, run.requirement()));
        long durationMs = Math.max(0L, System.currentTimeMillis() - startedAt);
        events.judgeFinished(run.id(), node, attempt, verdict, durationMs);
        return verdict;
    }

    /** 把当前节点收口并直接关闭整条运行（用于取消与裁判故障终止，保留已产生用量）。 */
    private void finishWithNodeOutcome(WorkflowRunVO run, NodeClose close,
                                       AgentFlowNodeResult result, RunCounters counters) {
        events.nodeFinished(run.id(), writeOutcome(close.running(), close.nodeStatus(), result, close.nodeErrMsg()));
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
        events.nodeSuspended(run.id(), suspended);
        events.runSuspended(run.id(), runs.progress(run.id(), new WorkflowRunProgressCommand(
                WorkflowRunStatus.SUSPENDED.name(), suspended.id(), inputTokens, outputTokens)));
        return suspended;
    }

    /** 挂起后接着走：节点与运行写回执行中并发出续跑事件，界面才不会一直停在挂起。 */
    private WorkflowNodeRunVO resumeNode(WorkflowRunVO run, WorkflowNodeRunVO node,
                                         long inputTokens, long outputTokens) {
        WorkflowNodeRunVO resumed = runs.updateNodeRun(node.id(), new WorkflowNodeRunCommand(
                WorkflowNodeRunStatus.RUNNING.name(), null, null, 0L, 0L, null));
        events.nodeResumed(run.id(), resumed);
        events.runResumed(run.id(), runs.progress(run.id(), new WorkflowRunProgressCommand(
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
        events.runFinished(run.id(), finished, reason);
    }

    /**
     * 节点输入正文：本次需求 + 上游事实 + 本节点主线任务 + 运行上下文。
     *
     * <p>需求放最前：它是本次运行要达成的目标，后面三段都是围绕它的事实与执行说明。
     *
     * <p>上游只给摘要不给全量历史：节点之间靠这份显式事实接力，聊天历史彼此隔离，
     * 否则回环一次就把两轮的上下文叠成四轮。</p>
     *
     * <p>各段各自起头标注：上游与运行上下文是事实，节点任务才是要干的事；
     * 不标注的话模型分不清哪段是新任务、哪段是上下文。</p>
     */
    private String nodeInput(WorkflowNodeRunVO node, String upstreamNote, int steps,
                             WorkflowRequirement requirement) {
        StringBuilder text = new StringBuilder();
        if (requirement != null) {
            text.append(requirement.toPromptBlock()).append("\n\n");
        }
        if (upstreamNote != null && !upstreamNote.isBlank()) {
            text.append(upstreamNote).append("\n\n");
        }
        text.append("【节点任务】下面是本节点要完成的主线任务，其余带【…】标题的段落是上下文事实，不是新任务：\n")
                .append(node.task());
        text.append("\n\n【运行上下文】这是工作流节点执行，本次运行已走 ").append(steps)
                .append(" 步；工作区与权限档位取自本次运行的目标工作区。");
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

    /**
     * 验收准则 = 节点自身的任务口径 + 本次用户需求，自定义验收标准另走一栏：
     * 裁判不能只拿节点任务自己脑补标准，「做到了没有」也由用户说了算。
     */
    private ReviewRequest reviewRequest(AgentFlowGraph graph, WorkflowNodeRunVO node,
                                        AgentFlowNodeResult result, WorkflowRequirement requirement) {
        String criteria = node.title() + "\n" + node.task();
        if (requirement != null) {
            criteria = criteria + "\n\n" + requirement.toPromptBlock();
        }
        return new ReviewRequest(
                criteria,
                node.acceptanceCriteria(),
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
