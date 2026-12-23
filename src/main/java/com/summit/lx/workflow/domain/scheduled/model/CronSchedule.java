package com.summit.lx.workflow.domain.scheduled.model;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;

/**
 * cron 日历调度：到点触发，与前一次跑多久无关。
 *
 * <p><b>只接受 5 段表达式</b>（分 时 日 月 周）。理由不是口味问题：调度器是 5 秒一轮扫表，
 * 若允许含秒的 6 段表达式，触发会稳定漂移甚至跳点。日历格点的解析交给 {@link CronTrigger}
 * 的实现在基础设施层完成（Spring CronExpression），领域模型本身不引 Spring。</p>
 *
 * <p><b>时区必须显式绑定</b>：DDL 的时间列统一按 UTC 存，而「每天 9 点」是业务时区的 9 点。
 * 创建时固化 {@code ZoneId}，用户之后改系统时区也不会让既有任务漂到别的时刻。</p>
 */
public record CronSchedule(String expression, ZoneId zone) implements ScheduleSpec {

    /**
     * 失败重试窗口：cron 没有「间隔」可乘百分比，固定 60 秒，且不越过下一个触发点。
     */
    public static final long RETRY_DELAY_MS = 60_000L;

    /** 分 时 日 月 周。 */
    private static final int FIELD_COUNT = 5;

    public CronSchedule {
        if (zone == null) {
            throw new IllegalArgumentException("cron 表达式必须绑定业务时区");
        }
        // 只在这里做段数与空白归一；字段级合法性由 CronTrigger 实现校验，
        // 创建任务时先算一次下一个格点，把非法表达式挡在落库之前。
        expression = normalize(expression);
    }

    @Override
    public ScheduledTaskScheduleType type() {
        return ScheduledTaskScheduleType.CRON;
    }

    @Override
    public Instant nextAfter(Instant reference, CronTrigger cron) {
        return cron.nextAfter(expression, zone, reference);
    }

    /** 短窗口重试，但绝不越过下一个触发点：否则重试会与正常触发撞在同一次运行上。 */
    @Override
    public long retryDelayMs(int retryIntervalPercent, Instant reference, CronTrigger cron) {
        Instant next = nextAfter(reference, cron);
        if (next == null) {
            return RETRY_DELAY_MS;
        }
        long untilNext = Duration.between(reference, next).toMillis();
        if (untilNext <= 0 || untilNext >= RETRY_DELAY_MS) {
            return RETRY_DELAY_MS;
        }
        return Math.max(MIN_RETRY_DELAY_MS, untilNext);
    }

    private static String normalize(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("cron 表达式不能为空");
        }
        String[] fields = raw.strip().split("\\s+");
        if (fields.length != FIELD_COUNT) {
            throw new IllegalArgumentException(
                    "cron 表达式必须为 5 段（分 时 日 月 周），当前 " + fields.length + " 段");
        }
        return String.join(" ", fields);
    }
}
