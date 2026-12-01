package com.summit.dp.tools.application.service;

import com.summit.core.conf.McpConfig;
import com.summit.dp.turn.domain.model.SubmitMode;
import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import lombok.Builder;

import java.nio.file.Path;

/**
 * 主执行与子执行显式携带能力、身份和档位，工具规则不再反查全局设置。
 *
 * @param role              编排角色：决定协作工具与话术；未声明按根执行处理
 * @param delegationEnabled 非团队会话是否允许委派（全局开关投影）；团队会话不看它
 * @param permissionMode    生效档位：只读意图已在上游收口，这里不再重算
 * @param mode              本次发送意图：只影响交互类工具的取舍（计划卡 / 选择卡 / 清单 / 协作）
 */
@Builder
public record ToolProcessingContext(Long agentId, Long teamId, boolean defaultAgent, OrchestrationRole role,
                                    boolean delegationEnabled, boolean vision,
                                    AgentPermissionMode permissionMode, SubmitMode mode,
                                    McpConfig mcpConfig, Path skillRoot, boolean projectMemory, boolean imageGeneration,
                                    boolean unattended) {

    /** 发送意图，永不为 {@code null}：未指定按普通提问。 */
    public SubmitMode submitMode() {
        return mode == null ? SubmitMode.AUTO : mode;
    }
}
