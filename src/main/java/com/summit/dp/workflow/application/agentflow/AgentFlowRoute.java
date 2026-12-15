package com.summit.dp.workflow.application.agentflow;

import com.summit.dp.agentflow.application.vo.WorkflowNodeRunVO;
import com.summit.dp.agentflow.domain.model.WorkflowRunStatus;

/**
 * 一步执行之后的去向：要么落到下一个节点，要么整条运行收口。
 *
 * @param next     下一个节点；收口时为 {@code null}
 * @param terminal 收口状态；继续走时为 {@code null}
 * @param reason   收口原因（预算用尽等），正常收手时为 {@code null}
 */
public record AgentFlowRoute(WorkflowNodeRunVO next, WorkflowRunStatus terminal, String reason) {

    public static AgentFlowRoute to(WorkflowNodeRunVO next) {
        return new AgentFlowRoute(next, null, null);
    }

    public static AgentFlowRoute finish(WorkflowRunStatus terminal, String reason) {
        return new AgentFlowRoute(null, terminal, reason);
    }

    /** 已经决定整条运行的终态，不再有下一步。 */
    public boolean finished() {
        return terminal != null;
    }
}
