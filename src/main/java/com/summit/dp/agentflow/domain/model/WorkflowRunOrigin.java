package com.summit.dp.agentflow.domain.model;

import com.summit.dp.shared.exception.ClientException;

/**
 * 构造运行实例的来源：模板、目标工作区、入口节点运行实例与本次需求。
 *
 * @param template    启动时读到的模板（标题与版本随之冻结进实例）
 * @param workspaceId 目标工作区，可为空（允许无工作区运行）
 * @param entryNodeId 入口节点运行实例 id；模板没有入口时为空
 * @param requirement 本次运行的用户需求描述；必填，启动即冻结
 */
public record WorkflowRunOrigin(Workflow template, Long workspaceId, Long entryNodeId,
                               WorkflowRequirement requirement) {

    public WorkflowRunOrigin {
        if (template == null) {
            throw new ClientException("工作流运行必须来自一份模板");
        }
        if (requirement == null) {
            throw new ClientException("需求描述不能为空");
        }
    }
}
