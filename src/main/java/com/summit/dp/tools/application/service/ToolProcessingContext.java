package com.summit.dp.tools.application.service;

import com.summit.core.conf.McpConfig;
import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import lombok.Builder;

import java.nio.file.Path;

/**
 * 主执行与子执行显式携带能力、身份和档位，工具规则不再反查全局设置。
 *
 * @param role              编排角色：决定协作工具与话术；未声明按根执行处理
 * @param delegationEnabled 非团队会话是否允许委派（全局开关投影）；团队会话不看它
 */
@Builder
public record ToolProcessingContext(Long agentId, Long teamId, boolean defaultAgent, OrchestrationRole role,
                                    boolean delegationEnabled, boolean vision,
                                    AgentPermissionMode permissionMode, boolean requirePlan,
                                    McpConfig mcpConfig, Path skillRoot, boolean projectMemory, boolean imageGeneration,
                                    boolean unattended) {
}
