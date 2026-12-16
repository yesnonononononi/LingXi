package com.summit.dp.agentflow.application.command;

/**
 * 启动一次工作流运行的命令。
 *
 * @param workflowId  要运行的模板
 * @param workspaceId 运行的目标工作区，可为空（允许无工作区运行）
 */
public record WorkflowRunCreateCommand(Long workflowId, Long workspaceId) {
}
