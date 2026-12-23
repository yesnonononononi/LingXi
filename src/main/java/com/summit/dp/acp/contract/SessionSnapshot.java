package com.summit.dp.acp.contract;

import java.time.Instant;
import java.util.List;

/**
 * 统一的会话快照视图：覆盖控制面建会、列表、加载与配置变更的返回值。
 *
 * <p>会话不持有发送模式：权限档位挂在 Agent 记录上（{@code permissionMode} 这一项就是默认智能体通道），
 * 单轮 {@code /plan} 开关只在 {@code session/prompt} 请求里出现，不成为会话状态。</p>
 */
public record SessionSnapshot(
        String sessionId,
        String cwd,
        String title,
        String status,
        String permissionMode,
        String modelId,
        List<ConfigOption> configOptions,
        Instant createdAt,
        Instant updatedAt
) {
}
