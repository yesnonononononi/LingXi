package com.summit.lx.tools.application.service;

import com.summit.core.conf.McpConfig;
import com.summit.lx.shared.model.AgentPermissionMode;
import lombok.Builder;

/**
 * 主执行与子执行显式携带能力、身份和档位，工具规则不再反查全局设置。
 *
 * @param role              编排角色：决定协作工具与话术；未声明按根执行处理
 * @param delegationEnabled 非团队会话是否允许委派（全局开关投影）；团队会话不看它
 * @param permissionMode    本轮生效档位（非空）：只读意图已在上游收口，这里不再重算
 * @param plan              本轮是否由 {@code /plan} 快捷命令发起：决定 {@code create_plan} 的取舍
 * @param deferRareTools    是否将 {@code ToolCatalog.DEFERRED_TOOLS} 里的低频工具下沉为按需披露；
 *                          仅内置默认智能体为真，自定义 Agent 与子代理按显式勾选常驻声明
 */
@Builder
public record ToolProcessingContext(Long agentId, Long teamId, OrchestrationRole role,
                                    boolean delegationEnabled, boolean vision,
                                    AgentPermissionMode permissionMode, boolean plan,
                                    McpConfig mcpConfig, boolean projectMemory, boolean imageGeneration,
                                    boolean unattended, boolean deferRareTools) {

    /** 档位不可为空：未指定按默认档，下游不再各自判空。 */
    public ToolProcessingContext {
        permissionMode = permissionMode == null ? AgentPermissionMode.DEFAULT : permissionMode;
    }
}
