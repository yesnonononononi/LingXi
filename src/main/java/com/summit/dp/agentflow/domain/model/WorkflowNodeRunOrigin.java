package com.summit.dp.agentflow.domain.model;

import com.summit.dp.shared.exception.ClientException;

/**
 * 节点运行实例的归属。
 *
 * @param workflowRuntimeId 所属运行实例
 * @param sessionId         归属会话
 * @param turnId            触发轮次，可为空
 */
public record WorkflowNodeRunOrigin(Long workflowRuntimeId, Long sessionId, Long turnId) {

    public WorkflowNodeRunOrigin {
        if (workflowRuntimeId == null) {
            throw new ClientException("节点运行实例必须归属一个运行实例");
        }
        if (sessionId == null) {
            throw new ClientException("节点运行实例必须归属一个会话");
        }
    }
}
