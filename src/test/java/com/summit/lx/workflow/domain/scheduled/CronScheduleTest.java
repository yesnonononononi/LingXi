package com.summit.lx.workflow.domain.scheduled;

import com.summit.lx.shared.model.AgentPermissionMode;
import com.summit.lx.workflow.domain.scheduled.model.CronSchedule;
import com.summit.lx.workflow.domain.scheduled.model.CronTrigger;
import com.summit.lx.workflow.domain.scheduled.model.ScheduledTask;
import com.summit.lx.workflow.domain.scheduled.model.ScheduledTaskSettlementPhase;
import com.summit.lx.workflow.domain.scheduled.model.ScheduledTaskStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * cron 调度口径测试：格点计算、时区绑定、表达式校验、重试窗口与「无后续触发点」的收口。
 */
class CronScheduleTest {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    /** 与基础设施实现同一口径的 cron 格点计算（测试直接拿 Spring 解析器）。 */
    private static final CronTrigger CRON = CronTriggerTestSupport.SPRING;

    @Test
    @DisplayName("每天 9 点：下一次格点按业务时区落在当天 9:00，而不是参考时刻加 24 小时")
    void nextOccurrenceFollowsBusinessZone() {
        CronSchedule schedule = new CronSchedule("0 9 * * *", SHANGHAI);
        // 2026-11-27T00:00Z == 上海当天 08:00
        Instant reference = Instant.parse("2026-11-27T00:00:00Z");

        assertEquals(Instant.parse("2026-11-27T01:00:00Z"), schedule.nextAfter(reference, CRON),
                "上海 09:00 对应 UTC 01:00");
        assertEquals(Duration.ofHours(1), Duration.between(reference, schedule.nextAfter(reference, CRON)));

        // 已经过了当天 9 点则顺延到次日同刻
        assertEquals(Instant.parse("2026-11-28T01:00:00Z"),
                schedule.nextAfter(Instant.parse("2026-11-27T05:00:00Z"), CRON));
    }

    @Test
    @DisplayName("同一表达式换时区，格点跟着变：时区是表达式的一部分，不是展示选项")
    void sameExpressionDifferentZoneYieldsDifferentInstant() {
        Instant reference = Instant.parse("2026-11-27T00:00:00Z");

        assertEquals(Instant.parse("2026-11-27T01:00:00Z"),
                new CronSchedule("0 9 * * *", SHANGHAI).nextAfter(reference, CRON));
        assertEquals(Instant.parse("2026-11-27T09:00:00Z"),
                new CronSchedule("0 9 * * *", ZoneId.of("UTC")).nextAfter(reference, CRON));
    }

    @Test
    @DisplayName("表达式校验：只收 5 段，4 段 / 6 段 / 非法字段一律在构造期拒绝，且文案点名段数")
    void onlyFiveFieldExpressionsAreAccepted() {
        // 断言文案而不是只断言异常类型：少了这段校验 Spring 也会拒（它按 6 段解析），
        // 只判类型的话「段数校验被删」根本抓不住，用户拿到的还会是一句英文含糊报错。
        assertTrue(assertThrows(IllegalArgumentException.class,
                        () -> new CronSchedule("9 * * *", SHANGHAI), "4 段必须拒绝")
                .getMessage().contains("5 段"), "4 段的错误文案必须点名段数");
        assertTrue(assertThrows(IllegalArgumentException.class,
                        () -> new CronSchedule("0 0 9 * * *", SHANGHAI),
                        "6 段（含秒位）必须拒绝：5 秒扫表下含秒表达式会漂移")
                .getMessage().contains("5 段"), "6 段的错误文案必须点名段数");
        assertThrows(IllegalArgumentException.class,
                () -> new CronSchedule("0 9 * * 8", SHANGHAI).nextAfter(Instant.now(), CRON),
                "星期越界必须拒绝");
        assertThrows(IllegalArgumentException.class, () -> new CronSchedule("  ", SHANGHAI),
                "空表达式必须拒绝");
        assertThrows(IllegalArgumentException.class, () -> new CronSchedule("0 9 * * *", null),
                "没有时区的 cron 是定时炸弹，必须拒绝");
    }

    @Test
    @DisplayName("重试窗口固定 60 秒，但绝不越过下一个触发点")
    void retryWindowNeverOvershootsNextOccurrence() {
        CronSchedule schedule = new CronSchedule("0 9 * * *", SHANGHAI);

        // 距下个格点 30 分钟：用固定 60 秒
        assertEquals(CronSchedule.RETRY_DELAY_MS,
                schedule.retryDelayMs(10, Instant.parse("2026-11-27T00:30:00Z"), CRON));
        // 距下个格点只剩 30 秒：缩到 30 秒，避免重试与正常触发撞在同一刻
        assertEquals(30_000L, schedule.retryDelayMs(10, Instant.parse("2026-11-27T00:59:30Z"), CRON));
        // 距下个格点只剩 1 秒：仍不低于统一下限
        assertEquals(5_000L, schedule.retryDelayMs(10, Instant.parse("2026-11-27T00:59:59Z"), CRON));
    }

    @Test
    @DisplayName("表达式已无后续格点（2 月 30 日）：结算直接收为 COMPLETED，不留永不触发的 ACTIVE 任务")
    void expressionWithoutFutureOccurrenceCompletesTheTask() {
        CronSchedule never = new CronSchedule("0 0 30 2 *", SHANGHAI);
        Instant reference = Instant.parse("2026-11-27T00:00:00Z");
        assertNull(never.nextAfter(reference, CRON), "2 月 30 日不会有下一次");

        ScheduledTask task = ScheduledTask.builder()
                .id(2001L)
                .title("永不触发")
                .inputText("巡检")
                .attachments(List.of())
                .permissionMode(AgentPermissionMode.READ_ONLY_REVIEW)
                .schedule(never)
                .retryIntervalPercent(10)
                .successCount(0)
                .maxConsecutiveRetries(0)
                .consecutiveRetryCount(0)
                .status(ScheduledTaskStatus.ACTIVE)
                .currentExecutionId(9101L)
                .currentSessionId(8101L)
                .nextRunAt(reference)
                .lastStartedAt(reference)
                .createdAt(reference)
                .updatedAt(reference)
                .build();

        ScheduledTaskSettlementPhase phase = task.settleSuccess(reference.plusSeconds(30), CRON);

        assertEquals(ScheduledTaskSettlementPhase.SUCCEEDED, phase);
        assertEquals(ScheduledTaskStatus.COMPLETED, task.getStatus());
        assertNull(task.getNextRunAt());
    }

    @Test
    @DisplayName("cron 任务正常结算：下次触发点取日历格点，不随本轮耗时漂移")
    void settlementUsesCalendarGridNotElapsedTime() {
        CronSchedule schedule = new CronSchedule("0 9 * * *", SHANGHAI);
        Instant started = Instant.parse("2026-11-26T01:00:00Z");
        ScheduledTask task = ScheduledTask.builder()
                .id(2002L)
                .title("日报")
                .inputText("汇总")
                .attachments(List.of())
                .permissionMode(AgentPermissionMode.READ_ONLY_REVIEW)
                .schedule(schedule)
                .retryIntervalPercent(10)
                .successCount(0)
                .maxConsecutiveRetries(0)
                .consecutiveRetryCount(0)
                .status(ScheduledTaskStatus.ACTIVE)
                .currentExecutionId(9102L)
                .currentSessionId(8102L)
                .nextRunAt(started)
                .lastStartedAt(started)
                .createdAt(started)
                .updatedAt(started)
                .build();

        // 本轮跑了 3 小时（到 UTC 04:00），下一次仍是次日上海 9:00，而不是 04:00 + 24h
        task.settleSuccess(Instant.parse("2026-11-26T04:00:00Z"), CRON);

        assertEquals(Instant.parse("2026-11-27T01:00:00Z"), task.getNextRunAt());
    }
}
