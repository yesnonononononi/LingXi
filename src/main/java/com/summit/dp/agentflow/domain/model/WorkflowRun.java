package com.summit.dp.agentflow.domain.model;

import com.summit.dp.shared.exception.ClientException;
import lombok.Builder;
import lombok.Getter;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * 工作流运行实例（表 {@code workflow_runtime}）。
 *
 * <p>启动时把模板标题、版本与本次需求描述冗余进来：模板之后被改名、改节点甚至被删，已发生的运行仍然
 * 说得出自己跑的是哪一版、为了什么而跑。入口与当前指针都指向 {@link WorkflowNodeRun} 的标识。</p>
 *
 * <p><b>运行是一级聚合，不寄生任何聊天会话</b>：工作区归属由 {@code workspaceId} 表达且可为空；
 * {@code sessionId} / {@code turnId} 只留给历史运行只读审计，新运行不再写入。</p>
 */
@Getter
public class WorkflowRun {

    private final Long id;
    private final Long workflowId;
    private final String workflowTitle;
    private final int workflowVersion;
    /** 本次运行的用户需求描述；启动即冻结，历史运行可为空。 */
    private final WorkflowRequirement requirement;
    private final Long workspaceId;
    private final Long sessionId;
    private final Long turnId;
    private final Long entryNodeId;
    private Long currentNodeId;
    private WorkflowRunStatus status;
    private long inputTokens;
    private long outputTokens;
    private Long durationMs;
    private int version;
    private Instant startAt;
    private Instant endAt;
    private final Instant createAt;
    private Instant updateAt;

    @Builder
    private WorkflowRun(Long id, Long workflowId, String workflowTitle, int workflowVersion,
                        WorkflowRequirement requirement, Long workspaceId,
                        Long sessionId, Long turnId, Long entryNodeId, Long currentNodeId, WorkflowRunStatus status,
                        long inputTokens, long outputTokens, Long durationMs, int version,
                        Instant startAt, Instant endAt, Instant createAt, Instant updateAt) {
        this.id = Objects.requireNonNull(id, "运行实例标识不能为空");
        this.workflowId = Objects.requireNonNull(workflowId, "运行实例必须记下模板标识");
        this.workflowTitle = Objects.requireNonNull(workflowTitle, "运行实例必须记下模板标题");
        this.workflowVersion = workflowVersion;
        this.requirement = requirement;
        this.workspaceId = workspaceId;
        this.sessionId = sessionId;
        this.turnId = turnId;
        this.entryNodeId = entryNodeId;
        this.currentNodeId = currentNodeId;
        this.status = Objects.requireNonNullElse(status, WorkflowRunStatus.PREPARED);
        this.inputTokens = inputTokens;
        this.outputTokens = outputTokens;
        this.durationMs = durationMs;
        this.version = Math.max(version, 1);
        this.startAt = startAt;
        this.endAt = endAt;
        this.createAt = Objects.requireNonNullElseGet(createAt, Instant::now);
        this.updateAt = Objects.requireNonNullElseGet(updateAt, () -> this.createAt);
    }

    /** 按模板当前版本建一份 PREPARED 实例，指针已经落在入口节点运行实例上；需求随之冻结。 */
    public static WorkflowRun prepare(long id, WorkflowRunOrigin origin, Instant now) {
        Workflow template = origin.template();
        return new WorkflowRun(id, template.getId(), template.getContent().title(), template.getTemplateVersion(),
                origin.requirement(), origin.workspaceId(), null, null, origin.entryNodeId(), origin.entryNodeId(),
                WorkflowRunStatus.PREPARED, 0, 0, null, 1, null, null, now, now);
    }

    /**
     * 推进运行态：状态、当前节点指针与累计用量一次写入。
     *
     * <p>首次进入 RUNNING 记开始时间；进入终态记结束时间并按起止时间算耗时。
     * 终态之后不再接受任何推进 —— 已结束的实例再被推进，界面看到的耗时与用量都成了假数。</p>
     */
    public void applyProgress(WorkflowRunProgress progress, Instant now) {
        if (status.isTerminal()) {
            throw new ClientException("工作流已结束，不能再推进: " + status);
        }
        this.status = progress.status();
        if (progress.currentNodeId() != null) {
            this.currentNodeId = progress.currentNodeId();
        }
        this.inputTokens = progress.inputTokens();
        this.outputTokens = progress.outputTokens();
        if (status == WorkflowRunStatus.RUNNING && startAt == null) {
            this.startAt = now;
        }
        if (status.isTerminal()) {
            this.endAt = now;
            this.durationMs = startAt == null ? null : Duration.between(startAt, endAt).toMillis();
        }
        this.version++;
        this.updateAt = now;
    }
}
