package com.summit.dp.workflow.infrastructure.agentflow;

import com.summit.dp.agentflow.application.vo.WorkflowNodeRunVO;
import com.summit.dp.agentflow.application.vo.WorkflowRunVO;
import com.summit.dp.workflow.infrastructure.stream.EventTransportHub;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 工作流实时事件出口：把运行态变化推给运行自己的事件桶。
 *
 * <p>载荷只带状态与指针，不带节点正文：事件是「该刷新了」的通知，权威快照永远走
 * {@code GET /workflow-runs/{runId}} 与 {@code GET /workflow-runs/{runId}/nodes} 对账。
 * 正文进事件会把一次状态变化变成几 MB 的推送。</p>
 *
 * <p><b>桶键是运行标识</b>：独立建模后运行不再寄生聊天会话，事件全部打进 {@code run.id} 分桶，
 * 由 {@code GET /workflow-runs/{runId}/events} 这条独立流消费。</p>
 */
@Component
@RequiredArgsConstructor
public class AgentFlowEventPublisher {

    public static final String RUN_STARTED = "workflow.run.started";
    public static final String NODE_STARTED = "workflow.node.started";
    public static final String NODE_SUSPENDED = "workflow.node.suspended";
    public static final String NODE_RESUMED = "workflow.node.resumed";
    public static final String NODE_FINISHED = "workflow.node.finished";
    public static final String JUDGE_STARTED = "workflow.judge.started";
    public static final String JUDGE_FINISHED = "workflow.judge.finished";
    public static final String EDGE_ROUTED = "workflow.edge.routed";
    public static final String RUN_SUSPENDED = "workflow.run.suspended";
    public static final String RUN_RESUMED = "workflow.run.resumed";
    public static final String RUN_FINISHED = "workflow.run.finished";

    private final EventTransportHub hub;

    public void runStarted(long runId, WorkflowRunVO run) {
        hub.publishBusiness(runId, RUN_STARTED,
                new RunPayload(run.id(), run.workflowId(), run.workflowTitle(), run.status(), null));
    }

    public void nodeStarted(long runId, WorkflowNodeRunVO node) {
        hub.publishBusiness(runId, NODE_STARTED, nodePayload(node));
    }

    /** 节点等人工审批而挂起：同一次执行暂停，批准后沿原节点续跑。 */
    public void nodeSuspended(long runId, WorkflowNodeRunVO node) {
        hub.publishBusiness(runId, NODE_SUSPENDED, nodePayload(node));
    }

    /** 审批通过，同一次执行沿原节点接着跑。 */
    public void nodeResumed(long runId, WorkflowNodeRunVO node) {
        hub.publishBusiness(runId, NODE_RESUMED, nodePayload(node));
    }

    public void nodeFinished(long runId, WorkflowNodeRunVO node) {
        hub.publishBusiness(runId, NODE_FINISHED, nodePayload(node));
    }

    /** 节点进入旁路只读审查：标记当前节点处于第 {@code attempt} 次裁判判定中。 */
    public void judgeStarted(long runId, WorkflowNodeRunVO node, int attempt) {
        hub.publishBusiness(runId, JUDGE_STARTED, new JudgePayload(
                node.workflowRuntimeId(), node.id(), node.templateNodeId(), node.title(),
                node.execCount(), attempt, null, null, null));
    }

    /** 旁路只读审查得出结论（含通过 / 不通过 / 裁判自身故障）与耗时。 */
    public void judgeFinished(long runId, WorkflowNodeRunVO node, int attempt,
                              ReviewVerdict verdict, long durationMs) {
        String outcome = resolveJudgeOutcome(verdict);
        String reason = verdict == null ? null : verdict.reason();
        hub.publishBusiness(runId, JUDGE_FINISHED, new JudgePayload(
                node.workflowRuntimeId(), node.id(), node.templateNodeId(), node.title(),
                node.execCount(), attempt, outcome, reason, Math.max(0L, durationMs)));
    }

    public void edgeRouted(long runId, WorkflowNodeRunVO from, WorkflowNodeRunVO to, boolean passed) {
        hub.publishBusiness(runId, EDGE_ROUTED,
                new EdgePayload(runId, from.id(), to.id(), passed ? "success" : "fail"));
    }

    /** @param reason 收口原因（预算用尽等）；正常收手为空 */
    public void runFinished(long runId, WorkflowRunVO run, String reason) {
        hub.publishBusiness(runId, RUN_FINISHED,
                new RunPayload(run.id(), run.workflowId(), run.workflowTitle(), run.status(), reason));
    }

    public void runSuspended(long runId, WorkflowRunVO run) {
        hub.publishBusiness(runId, RUN_SUSPENDED,
                new RunPayload(run.id(), run.workflowId(), run.workflowTitle(), run.status(), null));
    }

    public void runResumed(long runId, WorkflowRunVO run) {
        hub.publishBusiness(runId, RUN_RESUMED,
                new RunPayload(run.id(), run.workflowId(), run.workflowTitle(), run.status(), null));
    }

    private static String resolveJudgeOutcome(ReviewVerdict verdict) {
        if (verdict == null || verdict.judgeFault()) {
            return "FAULT";
        }
        return verdict.passed() ? "PASSED" : "FAILED";
    }

    private static NodePayload nodePayload(WorkflowNodeRunVO node) {
        return new NodePayload(node.workflowRuntimeId(), node.id(), node.templateNodeId(), node.title(),
                node.status(), node.execCount());
    }

    public record RunPayload(long runId, Long workflowId, String workflowTitle, String status, String reason) {
    }

    public record NodePayload(long runId, long nodeRunId, Long templateNodeId, String title,
                              String status, int execCount) {
    }

    public record JudgePayload(long runId, long nodeRunId, Long templateNodeId, String title,
                               int execCount, int attempt, String outcome, String reason, Long durationMs) {
    }

    public record EdgePayload(long runId, long fromNodeRunId, long toNodeRunId, String branch) {
    }
}
