package com.summit.dp.agentflow.domain.model;

import com.summit.dp.shared.exception.ClientException;

/** 工作流运行实例状态。终态是 SUCCEEDED / FAILED / CANCELLED / INTERRUPTED，终态之后不再接受推进。 */
public enum WorkflowRunStatus {

    /** 已按模板冻结出一份实例，尚未开始执行。 */
    PREPARED,
    RUNNING,
    /** 当前节点等人工审批或人工抉择，批准后沿同一节点续跑（不是终态）。 */
    SUSPENDED,
    SUCCEEDED,
    FAILED,
    CANCELLED,
    /** 进程异常退出时运行还停在半路，启动清扫收口成这一档。 */
    INTERRUPTED;

    public boolean isTerminal() {
        return this == SUCCEEDED || this == FAILED || this == CANCELLED || this == INTERRUPTED;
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
