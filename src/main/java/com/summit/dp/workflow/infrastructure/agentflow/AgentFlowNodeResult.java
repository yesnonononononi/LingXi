package com.summit.dp.workflow.infrastructure.agentflow;

/**
 * 一次节点执行的实测结论。
 *
 * @param completed       执行体是否正常跑完（硬异常、挂起、被取消都是 {@code false}）
 * @param output          执行体最终答复正文
 * @param errMsg          失败原因；{@code completed} 为 {@code true} 时为空
 * @param inputTokens     输入 token 实测值
 * @param outputTokens    输出 token 实测值
 * @param durationMs      执行耗时
 * @param modelId         节点 Agent 绑定的模型，只读裁判的回落模型
 * @param evidenceSummary 客观工具事实摘要（改过的文件、跑过的命令与退出码）
 */
public record AgentFlowNodeResult(boolean completed, String output, String errMsg,
                                  long inputTokens, long outputTokens, long durationMs,
                                  Long modelId, String evidenceSummary) {
}
