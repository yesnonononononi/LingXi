package com.summit.dp.workflow.application.agentflow;

import com.summit.dp.agentflow.application.command.WorkflowRequirementCommand;

/**
 * 触发一次工作流运行的请求：目标工作区与本次需求描述。
 *
 * @param workspaceId 运行的目标工作区，可为空（允许无工作区运行）
 * @param requirement 本次运行的需求描述；必填
 */
public record AgentFlowStartCommand(Long workspaceId, WorkflowRequirementCommand requirement) {
}
