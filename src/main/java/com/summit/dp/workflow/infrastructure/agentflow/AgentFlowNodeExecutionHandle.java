package com.summit.dp.workflow.infrastructure.agentflow;

/**
 * 节点子执行建立后的登记句柄。
 *
 * @param executionId  本次节点执行的框架 executionId，供停止控制登记
 * @param subSessionId 本次节点执行所属的独立子会话标识，可为空
 */
public record AgentFlowNodeExecutionHandle(String executionId, Long subSessionId) {
}
