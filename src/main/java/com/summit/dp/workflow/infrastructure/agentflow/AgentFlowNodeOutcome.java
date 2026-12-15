package com.summit.dp.workflow.infrastructure.agentflow;

/**
 * 节点执行的四种收束方式，与「跑完」并列。
 *
 * <p>为什么不用 {@code completed} 布尔量：挂起、被取消、失败对调度方的含义完全不同 ——
 * 挂起要落 SUSPENDED 并等人工输入，取消要把整条运行收成 CANCELLED，只有失败才进失败分支。
 * 塞进一个布尔量就只能靠 errMsg 文案猜，猜错一次就把挂起当成业务失败路由走了。</p>
 */
public enum AgentFlowNodeOutcome {

    /** 执行体正常跑完，产出正文。 */
    COMPLETED,
    /** 等人工审批或人工选择而挂起；批准后沿同一节点续跑。 */
    SUSPENDED,
    /** 执行被取消（用户停止或审批拒绝导致无法继续）。 */
    CANCELLED,
    /** 硬异常：Agent 不存在、模型不可用、执行崩了。 */
    FAILED
}
