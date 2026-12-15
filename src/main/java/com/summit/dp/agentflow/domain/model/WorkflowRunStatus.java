package com.summit.dp.agentflow.domain.model;

import com.summit.dp.shared.exception.ClientException;

/** 工作流运行实例状态。终态是 SUCCEEDED / FAILED / CANCELLED，终态之后不再接受推进。 */
public enum WorkflowRunStatus {

    /** 已按模板冻结出一份实例，尚未开始执行。 */
    PREPARED,
    RUNNING,
    SUCCEEDED,
    FAILED,
    CANCELLED;

    public boolean isTerminal() {
        return this == SUCCEEDED || this == FAILED || this == CANCELLED;
    }

    public static WorkflowRunStatus parse(String value) {
        if (value == null || value.isBlank()) {
            throw new ClientException("工作流运行状态不能为空");
        }
        try {
            return valueOf(value.trim());
        } catch (IllegalArgumentException e) {
            throw new ClientException("未知的工作流运行状态: " + value);
        }
    }
}
