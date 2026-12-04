package com.summit.dp.workflow.application.scheduled;

/**
 * 定时任务创建与更新命令。
 *
 * <p>调度参数按 {@code scheduleType} 二选一：固定间隔只看 {@code intervalMs}，
 * cron 只看 {@code cronExpression} + {@code timezone}。两者同时给出时以判别码为准，
 * 不做「自动猜」——猜错的代价是任务在用户不知情的节奏上跑。</p>
 */
public record ScheduledTaskCommand(
        String title,
        String inputText,
        Long modelId,
        Long agentId,
        Long workspaceId,
        String permissionMode,
        /** 调度类型：{@code FIXED_INTERVAL}（缺省）/ {@code CRON}。 */
        String scheduleType,
        /** 固定间隔毫秒，仅固定间隔调度使用。 */
        Long intervalMs,
        /** 5 段 cron 表达式（分 时 日 月 周），仅 cron 调度使用。 */
        String cronExpression,
        /** cron 的业务时区标识，留空取运行环境时区。 */
        String timezone,
        Integer retryIntervalPercent,
        /** 目标成功次数；{@code null} 或非正数都表示不限次数。 */
        Integer targetSuccessCount,
        Integer maxConsecutiveRetries,
        Boolean runImmediately
) {
}
