package com.summit.dp.workflow.application.agentflow;

/**
 * 一次工作流运行的入口参数。
 *
 * @param workspaceId 运行的目标工作区，可为空（允许无工作区运行）；节点执行继承它的工作区与权限档位
 */
public record AgentFlowStartCommand(Long workspaceId) {
}
