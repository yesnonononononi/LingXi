package com.summit.dp.workflow.application.chat;

import com.summit.dp.shared.model.WorkspaceType;
import com.summit.dp.user_configs.application.policy.AgentPermissionMode;

/**
 * 每次执行的可选运行覆写：用于定时任务等无人值守场景独立指定权限档位与运行环境，
 * 而不污染面向交互请求的 {@link ChatCommand}。
 */
public record ExecutionOverrides(
        AgentPermissionMode permissionMode,
        WorkspaceType workspaceType,
        boolean unattended,
        Long scheduledTaskId
) {
    /** 普通交互请求：完全沿用全局配置，不开启无人值守拦截。 */
    public static final ExecutionOverrides NONE = new ExecutionOverrides(null, null, false, null);
}
