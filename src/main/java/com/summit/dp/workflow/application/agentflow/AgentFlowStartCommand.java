package com.summit.dp.workflow.application.agentflow;

/**
 * 一次工作流运行的入口参数。
 *
 * @param sessionId 运行归属的会话；节点执行继承它的工作区与权限档位
 * @param turnId    归属轮次，可为空（工作流常由右侧面板直接触发，不对应某一轮对话）
 */
public record AgentFlowStartCommand(Long sessionId, Long turnId) {
}
