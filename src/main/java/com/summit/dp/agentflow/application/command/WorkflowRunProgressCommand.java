package com.summit.dp.agentflow.application.command;

import com.summit.dp.agentflow.domain.model.WorkflowRunProgress;
import com.summit.dp.agentflow.domain.model.WorkflowRunStatus;

/**
 * 运行实例推进命令。
 *
 * @param status        推进后的状态
 * @param currentNodeId 当前节点（节点运行实例 id）；为空表示不改指针
 * @param inputTokens   累计输入 token，为空按既有值
 * @param outputTokens  累计输出 token，为空按既有值
 */
public record WorkflowRunProgressCommand(String status, Long currentNodeId, Long inputTokens, Long outputTokens) {

    public WorkflowRunProgress toProgress(long currentInputTokens, long currentOutputTokens) {
        return new WorkflowRunProgress(WorkflowRunStatus.parse(status), currentNodeId,
                inputTokens == null ? currentInputTokens : inputTokens,
                outputTokens == null ? currentOutputTokens : outputTokens);
    }
}
