package com.summit.dp.workflow.domain.scheduled.model;

import org.springframework.scheduling.support.CronExpression;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/**
 * cron 日历调度：到点触发，与前一次跑多久无关。
 *
 * <p><b>只接受 5 段表达式</b>（分 时 日 月 周）。理由不是口味问题：调度器是 5 秒一轮扫表，
 * 若允许含秒的 6 段表达式，触发会稳定漂移甚至跳点。解析由 Spring 自带
 * {@link CronExpression} 完成（补上秒位 {@code 0 } 后交给它），不引第三方库。</p>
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
        String normalized = normalize(expression);
        // 构造期就把非法表达式挡在门外：入聚合之后再炸，错误会跑到结算线程里没人看见。
        parse(normalized);
        expression = normalized;
    }

    @Override
    public ScheduledTaskScheduleType type() {
        return ScheduledTaskScheduleType.CRON;
    }

    @Override
    public Instant nextAfter(Instant reference) {
        ZonedDateTime next = parse(expression).next(reference.atZone(zone));
        return next == null ? null : next.toInstant();
    }

    /** 短窗口重试，但绝不越过下一个触发点：否则重试会与正常触发撞在同一次运行上。 */
    @Override
    public long retryDelayMs(int retryIntervalPercent, Instant reference) {
        Instant next = nextAfter(reference);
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

    /** 秒位固定补 0：5 段表达式在 Spring 侧等价于「每分 0 秒」，与 5 秒扫描粒度相容。 */
    private static CronExpression parse(String normalized) {
        try {
            return CronExpression.parse("0 " + normalized);
        } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException("cron 表达式非法: " + invalid.getMessage());
        }
    }
}
