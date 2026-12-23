package com.summit.lx.workflow.domain.scheduled.model;

import java.time.Instant;

/**
 * 固定间隔调度：跑完歇 N 毫秒再触发下一次。
 *
 * <p>下一次触发严格按参考时刻（通常是上次完成时间）顺延，所以单轮耗时越长，
 * 实际周期越长 —— 这是刻意设计：堆积触发比周期漂移危险得多。</p>
 */
public record FixedIntervalSchedule(long intervalMs) implements ScheduleSpec {

    /** 最小间隔：过短会把模型接口打爆。 */
    public static final long MIN_INTERVAL_MS = 10_000L;

    public FixedIntervalSchedule {
        if (intervalMs < MIN_INTERVAL_MS) {
            throw new IllegalArgumentException("定时间隔不能小于 " + (MIN_INTERVAL_MS / 1000) + " 秒");
        }
    }

    @Override
    public ScheduledTaskScheduleType type() {
        return ScheduledTaskScheduleType.FIXED_INTERVAL;
    }

    @Override
    public Instant nextAfter(Instant reference, CronTrigger cron) {
        return reference.plusMillis(intervalMs);
    }

    /** 百分比短窗口，不做指数退避：每次重试都是同一个窗口。 */
    @Override
    public long retryDelayMs(int retryIntervalPercent, Instant reference, CronTrigger cron) {
        double scaled = intervalMs * (Math.clamp(retryIntervalPercent, 1, 100) / 100.0);
        return Math.max(MIN_RETRY_DELAY_MS, Math.round(scaled));
    }
}
