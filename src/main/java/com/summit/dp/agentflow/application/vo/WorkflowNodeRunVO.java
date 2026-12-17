package com.summit.dp.agentflow.application.vo;

import com.summit.dp.agentflow.domain.model.WorkflowNodeContent;
import com.summit.dp.agentflow.domain.model.WorkflowNodeRun;

import java.time.Instant;

/** 节点运行实例读模型：冻结配置与运行结果一并给出。 */
public record WorkflowNodeRunVO(Long id, Long workflowRuntimeId, Long sessionId, Long turnId,
                                Long templateNodeId, Long agentId, String agentName, String title, String task,
                                String acceptanceCriteria, Long nextIdIfSuccess, Long nextIdIfFail,
                                int sortOrder, int posX, int posY,
                                String status, int execCount, String output, String errMsg,
                                long inputTokens, long outputTokens, Long durationMs, int version,
                                Instant startAt, Instant endAt, Instant createAt, Instant updateAt,
                                Long subSessionId) {

    public static WorkflowNodeRunVO from(WorkflowNodeRun nodeRun) {
        WorkflowNodeContent content = nodeRun.getContent();
        return new WorkflowNodeRunVO(nodeRun.getId(), nodeRun.getWorkflowRuntimeId(), nodeRun.getSessionId(),
                nodeRun.getTurnId(), nodeRun.getTemplateNodeId(), content.agentId(), content.agentName(),
                content.title(), content.task(), content.acceptanceCriteria(),
                content.nextIdIfSuccess(), content.nextIdIfFail(), content.sortOrder(), content.posX(),
                content.posY(), nodeRun.getStatus().name(),
                nodeRun.getExecCount(), nodeRun.getOutput(), nodeRun.getErrMsg(), nodeRun.getInputTokens(),
                nodeRun.getOutputTokens(), nodeRun.getDurationMs(), nodeRun.getVersion(),
                nodeRun.getStartAt(), nodeRun.getEndAt(), nodeRun.getCreateAt(), nodeRun.getUpdateAt(),
                nodeRun.getSubSessionId());
    }
}
