package com.summit.dp.agentflow.application.vo;

import com.summit.dp.agentflow.domain.model.WorkflowRequirement;
import com.summit.dp.agentflow.domain.model.WorkflowRun;

import java.time.Instant;

/** 工作流运行实例读模型；需求描述随运行一并给出，历史运行可为空。 */
public record WorkflowRunVO(Long id, Long workflowId, String workflowTitle, int workflowVersion,
                            WorkflowRequirement requirement,
                            Long workspaceId, Long sessionId, Long turnId, Long entryNodeId, Long currentNodeId,
                            String status, long inputTokens, long outputTokens, Long durationMs, int version,
                            Instant startAt, Instant endAt, Instant createAt, Instant updateAt) {

    public static WorkflowRunVO from(WorkflowRun run) {
        return new WorkflowRunVO(run.getId(), run.getWorkflowId(), run.getWorkflowTitle(), run.getWorkflowVersion(),
                run.getRequirement(), run.getWorkspaceId(), run.getSessionId(), run.getTurnId(),
                run.getEntryNodeId(), run.getCurrentNodeId(), run.getStatus().name(), run.getInputTokens(),
                run.getOutputTokens(), run.getDurationMs(), run.getVersion(), run.getStartAt(), run.getEndAt(),
                run.getCreateAt(), run.getUpdateAt());
    }
}
