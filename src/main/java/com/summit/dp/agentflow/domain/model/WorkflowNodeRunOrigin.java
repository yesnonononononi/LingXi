package com.summit.dp.agentflow.domain.model;

import com.summit.dp.shared.exception.ClientException;

/**
 * 节点运行实例的归属。
 *
 * @param workflowRuntimeId 所属运行实例：节点实例只认它自己的运行，与聊天会话无关
 */
public record WorkflowNodeRunOrigin(Long workflowRuntimeId) {

    public WorkflowNodeRunOrigin {
        if (workflowRuntimeId == null) {
            throw new ClientException("节点运行实例必须归属一个运行实例");
        }
    }
}
