package com.summit.dp.workflow.infrastructure.agentflow;

/**
 * 一次节点执行的实测结论。
 *
 * @param outcome         执行如何收束（跑完 / 挂起 / 取消 / 失败）
 * @param executionId     承载这次执行的执行标识；挂起后靠它等续跑结果，未建执行时为空
 * @param output          执行体最终答复正文
 * @param errMsg          失败或挂起的原因；正常跑完时为空
 * @param inputTokens     输入 token 实测值
 * @param outputTokens    输出 token 实测值
 * @param durationMs      执行耗时
 * @param modelId         节点 Agent 绑定的模型，只读裁判的回落模型
 * @param evidenceSummary 客观工具事实摘要（改过的文件、跑过的命令与退出码）
 */
public record AgentFlowNodeResult(AgentFlowNodeOutcome outcome, String executionId, String output, String errMsg,
                                  long inputTokens, long outputTokens, long durationMs,
                                  Long modelId, String evidenceSummary) {

    /** 连执行都没建立起来的失败：没有执行标识，也没有任何工具事实。 */
    public static AgentFlowNodeResult failed(String errMsg, Long modelId, long durationMs) {
        return new AgentFlowNodeResult(AgentFlowNodeOutcome.FAILED, null, null, errMsg, 0L, 0L, durationMs,
                modelId, "无工具调用记录");
    }

    /** 执行体正常跑完：只有这一档才进入成败判定与分支路由。 */
    public boolean completed() {
        return outcome == AgentFlowNodeOutcome.COMPLETED;
    }

    /** 等人工输入而挂起：同一节点的同一次执行还没结束。 */
    public boolean suspended() {
        return outcome == AgentFlowNodeOutcome.SUSPENDED;
    }

    /** 执行被取消：整条运行跟着收成 CANCELLED，不进失败分支。 */
    public boolean cancelled() {
        return outcome == AgentFlowNodeOutcome.CANCELLED;
    }
}
