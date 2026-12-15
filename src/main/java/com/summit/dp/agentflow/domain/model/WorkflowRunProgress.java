package com.summit.dp.agentflow.domain.model;

import com.summit.dp.shared.exception.ClientException;

/**
 * 一次运行推进的内容：状态、当前节点指针与累计用量。
 *
 * @param status        推进后的状态
 * @param currentNodeId 当前节点（节点运行实例 id）；为空表示不改指针
 * @param inputTokens   累计输入 token
 * @param outputTokens  累计输出 token
 */
public record WorkflowRunProgress(WorkflowRunStatus status, Long currentNodeId, long inputTokens, long outputTokens) {

    public WorkflowRunProgress {
        if (status == null) {
            throw new ClientException("工作流运行状态不能为空");
        }
        if (inputTokens < 0 || outputTokens < 0) {
            throw new ClientException("Token 用量不能为负");
        }
    }
}
