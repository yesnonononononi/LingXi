package com.summit.dp.workflow.infrastructure.tools.arguments;

import lombok.Data;

import java.util.Arrays;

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

    /** 固定间隔的时长：值与单位分开给，省掉模型自己算毫秒的乘法错误。 */
    @Data
    public static class IntervalArgument {
        private Integer value;
        private String unit;
    }

    /** 模型可选的间隔单位：秒级交给工具没有真实需求，且会逼近调度扫描粒度。 */
    public enum IntervalUnit {
        MINUTE, HOUR, DAY;

        public static IntervalUnit parse(String raw) {
            if (raw == null || raw.isBlank()) {
                throw new ToolArgumentException("interval.unit 不能为空，可选 " + Arrays.toString(values()));
            }
            try {
                return valueOf(raw.trim().toUpperCase());
            } catch (IllegalArgumentException unknown) {
                throw new ToolArgumentException(
                        "不支持的间隔单位: " + raw + "，可选 " + Arrays.toString(values()));
            }
        }
    }
}
