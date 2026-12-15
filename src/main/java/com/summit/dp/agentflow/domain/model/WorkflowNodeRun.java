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
                            WorkflowNodeContent content, WorkflowNodeRunStatus status, int execCount,
                            String output, String errMsg, long inputTokens, long outputTokens, Long durationMs,
                            int version, Instant startAt, Instant endAt, Instant createAt, Instant updateAt) {
        this.id = Objects.requireNonNull(id, "节点运行实例标识不能为空");
        this.workflowRuntimeId = Objects.requireNonNull(workflowRuntimeId, "节点运行实例必须归属一个运行实例");
        this.sessionId = Objects.requireNonNull(sessionId, "节点运行实例必须归属一个会话");
        this.turnId = turnId;
        this.templateNodeId = Objects.requireNonNull(templateNodeId, "节点运行实例必须记下模板来源");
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
                node.getId(), node.getContent(), WorkflowNodeRunStatus.PREPARED, 0,
                null, null, 0, 0, null, 1, null, null, now, now);
    }

    /**
     * 记录一次执行结论。
     *
     * <p>每次进入 RUNNING 记一次执行次数（重试也计）；进入终态记结束时间，
     * 输出、失败原因与用量整份覆盖上一轮的结果。终态之后不再接受结论。</p>
     */
    public void applyOutcome(WorkflowNodeOutcome outcome, Instant now) {
        if (status.isTerminal()) {
            throw new ClientException("节点运行已结束，不能再变更: " + status);
        }
        this.status = outcome.status();
        if (status == WorkflowNodeRunStatus.RUNNING) {
            this.execCount++;
            if (startAt == null) {
                this.startAt = now;
            }
        }
        if (status.isTerminal()) {
            this.endAt = now;
            this.durationMs = startAt == null ? null : Duration.between(startAt, endAt).toMillis();
        }
        if (outcome.durationMs() != null) {
            this.durationMs = outcome.durationMs();
        }
        this.output = outcome.output();
        this.errMsg = outcome.errMsg();
        this.inputTokens = outcome.inputTokens();
        this.outputTokens = outcome.outputTokens();
        this.version++;
        this.updateAt = now;
    }
}
