package com.summit.dp.agentflow.application.vo;

import com.summit.dp.agentflow.domain.model.WorkflowNode;
import com.summit.dp.agentflow.domain.model.WorkflowNodeContent;

import java.time.Instant;

/** 工作流模板节点的读模型。 */
public record WorkflowNodeVO(Long id, Long agentId, String agentName, String title, String task,
                             String acceptanceCriteria, Long nextIdIfSuccess, Long nextIdIfFail,
                             int sortOrder, int posX, int posY,
                             int version, Instant createAt, Instant updateAt) {

    public static WorkflowNodeVO from(WorkflowNode node) {
        WorkflowNodeContent content = node.getContent();
        return new WorkflowNodeVO(node.getId(), content.agentId(), content.agentName(), content.title(),
                content.task(), content.acceptanceCriteria(), content.nextIdIfSuccess(), content.nextIdIfFail(),
                content.sortOrder(), content.posX(), content.posY(),
                node.getVersion(), node.getCreateAt(), node.getUpdateAt());
    }
}
