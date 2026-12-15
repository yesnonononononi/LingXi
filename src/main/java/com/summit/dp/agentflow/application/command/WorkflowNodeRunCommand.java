package com.summit.dp.agentflow.application.command;

import com.summit.dp.agentflow.domain.model.WorkflowNodeOutcome;
import com.summit.dp.agentflow.domain.model.WorkflowNodeRunStatus;

/**
 * 节点执行结论的写入命令。
 *
 * @param status       结论状态
 * @param output       输出正文
 * @param errMsg       失败原因
 * @param inputTokens  本次输入 token，为空按 0
 * @param outputTokens 本次输出 token，为空按 0
 * @param durationMs   实测耗时，可为空
 */
public record WorkflowNodeRunCommand(String status, String output, String errMsg,
                                     Long inputTokens, Long outputTokens, Long durationMs) {

    public WorkflowNodeOutcome toOutcome() {
        return new WorkflowNodeOutcome(WorkflowNodeRunStatus.parse(status), output, errMsg,
                valueOf(inputTokens), valueOf(outputTokens), durationMs);
    }

    private static long valueOf(Long value) {
        return value == null ? 0L : value;
    }
}
