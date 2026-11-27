package com.summit.dp.workflow.application.scheduled;

/**
 * 定时任务创建与更新命令。
 */
public record ScheduledTaskCommand(
        String title,
        String inputText,
        Long modelId,
        Long agentId,
        Long workspaceId,
        String permissionMode,
        Long intervalMs,
        Integer retryIntervalPercent,
        Integer targetSuccessCount,
        Integer maxConsecutiveRetries,
        Boolean runImmediately
) {
}
