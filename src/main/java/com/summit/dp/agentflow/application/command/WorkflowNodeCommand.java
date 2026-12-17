package com.summit.dp.agentflow.application.command;

import com.summit.dp.agentflow.domain.model.WorkflowNodeContent;

/**
 * 单个工作流节点的写入命令。
 *
 * @param id                 节点标识；为空表示新节点，由应用层分配
 * @param agentId            执行该节点的 Agent
 * @param agentName          冗余展示的 Agent 名称
 * @param title              节点标题
 * @param task               交给 Agent 的任务正文
 * @param acceptanceCriteria 可选的自定义验收标准，只交给只读审查裁判
 * @param nextIdIfSuccess    成功后的后继节点（模板节点 id）
 * @param nextIdIfFail       失败后的后继节点（模板节点 id）
 * @param sortOrder          画布与列表顺序，为空按 0
 * @param posX               画布横坐标，为空按 0
 * @param posY               画布纵坐标，为空按 0
 */
public record WorkflowNodeCommand(Long id, Long agentId, String agentName, String title, String task,
                                  String acceptanceCriteria,
                                  Long nextIdIfSuccess, Long nextIdIfFail,
                                  Integer sortOrder, Integer posX, Integer posY) {

    public WorkflowNodeContent toContent() {
        return new WorkflowNodeContent(agentId, agentName, title, task, acceptanceCriteria,
                nextIdIfSuccess, nextIdIfFail, valueOf(sortOrder), valueOf(posX), valueOf(posY));
    }

    private static int valueOf(Integer value) {
        return value == null ? 0 : value;
    }
}
