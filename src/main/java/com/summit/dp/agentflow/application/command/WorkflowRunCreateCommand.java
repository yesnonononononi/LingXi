package com.summit.dp.agentflow.application.command;

/**
 * 启动一次工作流运行的命令。
 *
 * @param workflowId 要运行的模板
 * @param sessionId  运行实例归属的会话
 * @param turnId     触发本次运行的轮次，可为空
 */
public record WorkflowRunCreateCommand(Long workflowId, Long sessionId, Long turnId) {
}
