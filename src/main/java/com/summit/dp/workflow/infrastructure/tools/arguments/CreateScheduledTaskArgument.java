package com.summit.dp.workflow.infrastructure.tools.arguments;

import lombok.Data;

/**
 * {@code create_scheduled_task} 的参数。
 *
 * <p>调度参数按 {@code scheduleType} 二选一：固定间隔看 {@code interval}，cron 看
 * {@code cronExpression}。判别码缺省时按「给了 cron 表达式就是 cron」推断，兼容模型漏填判别码。</p>
 *
 * <p>不暴露权限档位、模型、Agent 与工作区：这些全部继承当前会话 —— 让模型决定无人值守任务的
 * 权限等于让它给自己提权。</p>
 */
@Data
public class CreateScheduledTaskArgument {

    private String title;
    private String inputText;
    private String scheduleType;
    private IntervalArgument interval;
    private String cronExpression;
    private String timezone;
    private Integer targetSuccessCount;
    private Integer maxConsecutiveRetries;
    private Integer retryIntervalPercent;
    private Boolean runImmediately;
}
