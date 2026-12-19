package com.summit.dp.workflow.application.session.contract;

import java.time.Instant;
import java.util.List;

/**
 * 统一的会话快照视图：覆盖控制面建会、列表、加载与配置变更的返回值。
 */
public record SessionSnapshot(
        String sessionId,
        String cwd,
        String title,
        String status,
        String currentMode,
        List<String> availableModes,
        String permissionMode,
        String modelId,
        List<ConfigOption> configOptions,
        Instant createdAt,
        Instant updatedAt
) {
}
