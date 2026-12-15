package com.summit.dp.agentflow.application.vo;

import com.summit.dp.agentflow.domain.model.Workflow;
import com.summit.dp.agentflow.domain.model.WorkflowContent;

import java.time.Instant;
import java.util.List;

/** 工作流模板读模型：模板与它的整张节点图一起返回。 */
public record WorkflowVO(Long id, String title, String description, Long entryNodeId, int runCount,
                         int templateVersion, List<WorkflowNodeVO> nodes, Instant createAt, Instant updateAt) {

    public static WorkflowVO from(Workflow template) {
        WorkflowContent content = template.getContent();
        return new WorkflowVO(template.getId(), content.title(), content.description(), content.entryNodeId(),
                template.getRunCount(), template.getTemplateVersion(),
                template.getNodes().stream().map(WorkflowNodeVO::from).toList(),
                template.getCreateAt(), template.getUpdateAt());
    }
}
