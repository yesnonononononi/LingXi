package com.summit.dp.agentflow.domain.model;

import com.summit.dp.shared.exception.ClientException;

/** 节点运行实例状态。终态是 SUCCEEDED / FAILED；想再换结论必须重新进入 RUNNING。 */
public enum WorkflowNodeRunStatus {

    PREPARED,
    RUNNING,
    SUCCEEDED,
    FAILED;

    public boolean isTerminal() {
        return this == SUCCEEDED || this == FAILED;
    }

    public static WorkflowNodeRunStatus parse(String value) {
        if (value == null || value.isBlank()) {
            throw new ClientException("节点执行状态不能为空");
        }
        try {
            return valueOf(value.trim());
        } catch (IllegalArgumentException e) {
            throw new ClientException("未知的节点执行状态: " + value);
        }
    }
}
