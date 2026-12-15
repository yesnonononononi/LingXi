package com.summit.dp.agentflow.domain.model;

import com.summit.dp.shared.exception.ClientException;

/** 节点运行实例状态。终态是 SUCCEEDED / FAILED / CANCELLED / INTERRUPTED；想再换结论必须重新进入 RUNNING。 */
public enum WorkflowNodeRunStatus {

    PREPARED,
    RUNNING,
    /** 节点执行等人工审批：同一次执行暂停，续跑不重复计执行次数。 */
    SUSPENDED,
    /** 只读裁判自己没判成，节点停在原地等用户拍板：既不退回重写也不放行通过。 */
    AWAITING_JUDGE_DECISION,
    SUCCEEDED,
    FAILED,
    CANCELLED,
    /** 进程异常退出时节点还在跑，启动清扫收口成这一档。 */
    INTERRUPTED;

    public boolean isTerminal() {
        return this == SUCCEEDED || this == FAILED || this == CANCELLED || this == INTERRUPTED;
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
