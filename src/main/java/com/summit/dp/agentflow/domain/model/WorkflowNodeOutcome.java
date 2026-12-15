package com.summit.dp.agentflow.domain.model;

import com.summit.dp.shared.exception.ClientException;

/**
 * 节点一次执行的结论。
 *
 * <p>{@code durationMs} 显式给出时以它为准，否则终态按起止时间推算 —— 执行方的实测耗时
 * 比库侧两次写入的时间差更接近真实。</p>
 *
 * @param status       结论状态
 * @param output       输出正文，可为空
 * @param errMsg       失败原因，可为空
 * @param inputTokens  本次输入 token
 * @param outputTokens 本次输出 token
 * @param durationMs   实测耗时，可为空
 */
public record WorkflowNodeOutcome(WorkflowNodeRunStatus status, String output, String errMsg,
                                  long inputTokens, long outputTokens, Long durationMs) {

    public WorkflowNodeOutcome {
        if (status == null) {
            throw new ClientException("节点执行状态不能为空");
        }
        if (inputTokens < 0 || outputTokens < 0) {
            throw new ClientException("Token 用量不能为负");
        }
        if (durationMs != null && durationMs < 0) {
            throw new ClientException("耗时不能为负");
        }
    }
}
