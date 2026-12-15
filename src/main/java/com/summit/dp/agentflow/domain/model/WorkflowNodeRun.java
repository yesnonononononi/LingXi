package com.summit.dp.agentflow.domain.model;

import com.summit.dp.shared.exception.ClientException;
import lombok.Builder;
import lombok.Getter;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * 节点运行实例（表 {@code workflow_node_runtime}）。
 *
 * <p>{@link #content} 是启动那一刻从模板节点拷来的冻结配置，运行期不再回读模板；
 * {@link #templateNodeId} 记下拷贝来源，跳转指针（{@code nextIdIf*}）指的就是模板节点 id。</p>
 */
@Getter
public class WorkflowNodeRun {

    private final Long id;
    private final Long workflowRuntimeId;
    private final Long sessionId;
    private final Long turnId;
    private final Long templateNodeId;
    private Long subSessionId;
    private final WorkflowNodeContent content;
    private WorkflowNodeRunStatus status;
    private int execCount;
    private String output;
    private String errMsg;
    private long inputTokens;
    private long outputTokens;
    private Long durationMs;
    private int version;
    private Instant startAt;
    private Instant endAt;
    private final Instant createAt;
    private Instant updateAt;

    @Builder
    private WorkflowNodeRun(Long id, Long workflowRuntimeId, Long sessionId, Long turnId, Long templateNodeId,
                            Long subSessionId, WorkflowNodeContent content, WorkflowNodeRunStatus status, int execCount,
                            String output, String errMsg, long inputTokens, long outputTokens, Long durationMs,
                            int version, Instant startAt, Instant endAt, Instant createAt, Instant updateAt) {
        this.id = Objects.requireNonNull(id, "节点运行实例标识不能为空");
        this.workflowRuntimeId = Objects.requireNonNull(workflowRuntimeId, "节点运行实例必须归属一个运行实例");
        this.sessionId = Objects.requireNonNull(sessionId, "节点运行实例必须归属一个会话");
        this.turnId = turnId;
        this.templateNodeId = Objects.requireNonNull(templateNodeId, "节点运行实例必须记下模板来源");
        this.subSessionId = subSessionId;
        this.content = Objects.requireNonNull(content, "节点运行实例必须带一份冻结配置");
        this.status = Objects.requireNonNullElse(status, WorkflowNodeRunStatus.PREPARED);
        this.execCount = execCount;
        this.output = output;
        this.errMsg = errMsg;
        this.inputTokens = inputTokens;
        this.outputTokens = outputTokens;
        this.durationMs = durationMs;
        this.version = Math.max(version, 1);
        this.startAt = startAt;
        this.endAt = endAt;
        this.createAt = Objects.requireNonNullElseGet(createAt, Instant::now);
        this.updateAt = Objects.requireNonNullElseGet(updateAt, () -> this.createAt);
    }

    /** 启动时冻结模板节点：配置原样拷贝，状态回到 PREPARED。 */
    public static WorkflowNodeRun freeze(long id, WorkflowNodeRunOrigin origin, WorkflowNode node, Instant now) {
        return new WorkflowNodeRun(id, origin.workflowRuntimeId(), origin.sessionId(), origin.turnId(),
                node.getId(), null, node.getContent(), WorkflowNodeRunStatus.PREPARED, 0,
                null, null, 0, 0, null, 1, null, null, now, now);
    }

    /**
     * 绑定节点当前执行使用的独立子会话标识（执行建立瞬间写入，不改变状态与执行次数）。
     */
    public void bindSubSession(Long subSessionId, Instant now) {
        if (subSessionId == null) {
            return;
        }
        this.subSessionId = subSessionId;
        this.version++;
        this.updateAt = now;
    }

    /**
     * 记录一次执行结论。
     *
     * <p>每次从「未执行」或终态重新进入 RUNNING 记一次执行次数（失败回环重跑也计），并从这一刻重新
     * 起算耗时；终态只能紧跟在 RUNNING 或 SUSPENDED 之后写 —— 已结束的节点想再出结论，必须先重新
     * 进入执行。这条约束正是失败回环的入口：回跳时先重新进入，再写新一轮结论，旧结论整份覆盖。</p>
     *
     * <p><b>挂起不是新一次执行</b>：等审批或等用户拍板而停下的节点回到 RUNNING 时不累加次数、
     * 也不重起计时，否则一个节点审批两次就把回环预算吃完了；挂起也不记结束时间，因为这次执行还没收尾。</p>
     */
    public void applyOutcome(WorkflowNodeOutcome outcome, Instant now) {
        switch (outcome.status()) {
            case RUNNING -> enterRun(now);
            case SUSPENDED, AWAITING_JUDGE_DECISION -> suspend(outcome.status());
            default -> endRun(outcome, now);
        }
        this.output = outcome.output();
        this.errMsg = outcome.errMsg();
        this.inputTokens = outcome.inputTokens();
        this.outputTokens = outcome.outputTokens();
        this.version++;
        this.updateAt = now;
    }

    /** 进入执行：新一次执行次数累加、上一轮结束时间与耗时作废；从挂起续跑只是接着跑。 */
    private void enterRun(Instant now) {
        if (status == WorkflowNodeRunStatus.SUSPENDED || status == WorkflowNodeRunStatus.AWAITING_JUDGE_DECISION) {
            status = WorkflowNodeRunStatus.RUNNING;
            return;
        }
        this.status = WorkflowNodeRunStatus.RUNNING;
        this.execCount++;
        this.startAt = now;
        this.endAt = null;
        this.durationMs = null;
    }

    /** 挂起：只能是正在跑的执行停下来等人工输入（等审批、等裁判故障抉择）。 */
    private void suspend(WorkflowNodeRunStatus target) {
        if (status != WorkflowNodeRunStatus.RUNNING) {
            throw new ClientException("节点不在执行中，不能挂起: " + status);
        }
        this.status = target;
    }

    /** 落终态：实测耗时为执行方给的准，否则按起止时间推算。 */
    private void endRun(WorkflowNodeOutcome outcome, Instant now) {
        if (status != WorkflowNodeRunStatus.RUNNING && status != WorkflowNodeRunStatus.SUSPENDED
                && status != WorkflowNodeRunStatus.AWAITING_JUDGE_DECISION) {
            throw new ClientException("节点不在执行中，不能写入结论: " + status);
        }
        this.status = outcome.status();
        this.endAt = now;
        this.durationMs = outcome.durationMs() != null ? outcome.durationMs()
                : (startAt == null ? null : Duration.between(startAt, endAt).toMillis());
    }
}
