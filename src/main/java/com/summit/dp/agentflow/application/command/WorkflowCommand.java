package com.summit.dp.agentflow.application.command;

import com.summit.dp.agentflow.domain.model.WorkflowContent;

import java.util.List;

/**
 * 工作流模板的写入命令。
 *
 * <p>节点按整份交付：模板是聚合，界面改完画布后一次提交整张图，服务端不做增量合并。</p>
 *
 * @param title       模板标题
 * @param description 模板说明
 * @param entryNodeId 入口节点（模板节点 id）
 * @param nodes       整份节点集合
 */
public record WorkflowCommand(String title, String description, Long entryNodeId, List<WorkflowNodeCommand> nodes) {

    public WorkflowContent toContent() {
        return new WorkflowContent(title, description, entryNodeId);
    }

    public List<WorkflowNodeCommand> nodesOrEmpty() {
        return nodes == null ? List.of() : nodes;
    }
}
