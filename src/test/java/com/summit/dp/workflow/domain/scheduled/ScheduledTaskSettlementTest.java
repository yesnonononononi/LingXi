package com.summit.dp.workflow.domain.scheduled;

import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import com.summit.dp.workflow.domain.scheduled.model.FixedIntervalSchedule;
import com.summit.dp.workflow.domain.scheduled.model.ScheduledTask;
import com.summit.dp.workflow.domain.scheduled.model.ScheduledTaskRunStatus;
import com.summit.dp.workflow.domain.scheduled.model.ScheduledTaskSettlementPhase;
import com.summit.dp.workflow.domain.scheduled.model.ScheduledTaskStatus;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 定时任务聚合结算口径测试：验证完成时间顺延、百分比短窗口重试（无退避）、
 * 连续重试耗尽归零、目标次数完结与运行中暂停边界。
 */
class ScheduledTaskSettlementTest {

    private static ScheduledTask newTask(long intervalMs, int retryPercent, int maxRetries, Integer targetSuccess) {
        Instant t0 = Instant.parse("2026-11-27T10:00:00Z");
        return ScheduledTask.builder()
                .id(1001L)
                .title("巡检")
                .inputText("检查日报")
                .attachments(List.of())
                .permissionMode(AgentPermissionMode.READ_ONLY_REVIEW)
                .schedule(new FixedIntervalSchedule(intervalMs))
                .retryIntervalPercent(retryPercent)
                .targetSuccessCount(targetSuccess)
                .successCount(0)
                .maxConsecutiveRetries(maxRetries)
                .consecutiveRetryCount(0)
                .status(ScheduledTaskStatus.ACTIVE)
                .currentExecutionId(9001L)
                .currentSessionId(8001L)
                .nextRunAt(t0)
                .lastStartedAt(t0)
                .createdAt(t0)
                .updatedAt(t0)
                .build();
    }

    @Test
    void successAdvancesNextRunFromFinishedAtAndCompletesAtTarget() {
        ScheduledTask task = newTask(600_000L, 10, 2, 2);
        Instant firstDone = Instant.parse("2026-11-27T10:02:30Z");

        ScheduledTaskSettlementPhase phase1 = task.settleSuccess(firstDone);

        assertEquals(ScheduledTaskSettlementPhase.SUCCEEDED, phase1);
        assertEquals(ScheduledTaskStatus.ACTIVE, task.getStatus());
        assertEquals(1, task.getSuccessCount());
        assertEquals(0, task.getConsecutiveRetryCount());
        assertEquals(ScheduledTaskRunStatus.SUCCEEDED, task.getLastRunStatus());
        assertEquals(8001L, task.getLastSessionId());
        assertNull(task.getCurrentExecutionId());
        assertNull(task.getCurrentSessionId());
        assertEquals(firstDone.plusMillis(600_000L), task.getNextRunAt());

        task = task.toBuilder()
                .status(ScheduledTaskStatus.ACTIVE)
                .currentExecutionId(9002L)
                .currentSessionId(8002L)
                .build();
        Instant secondDone = Instant.parse("2026-11-27T10:15:00Z");

        ScheduledTaskSettlementPhase phase2 = task.settleSuccess(secondDone);

        assertEquals(ScheduledTaskSettlementPhase.SUCCEEDED, phase2);
        assertEquals(ScheduledTaskStatus.COMPLETED, task.getStatus());
        assertEquals(2, task.getSuccessCount());
        assertNull(task.getNextRunAt());
    }

    @Test
    void failureRetriesWithFixedPercentageWindowAndResetsAfterExhaustion() {
        // 10 分钟 = 600_000ms，10% = 60_000ms（不做退避，每次都是 60s）
        ScheduledTask task = newTask(600_000L, 10, 2, null);
        Instant fail1 = Instant.parse("2026-11-27T10:01:00Z");

        assertEquals(ScheduledTaskSettlementPhase.RETRY_SCHEDULED, task.settleFailure("timeout 1", fail1));
        assertEquals(ScheduledTaskStatus.ACTIVE, task.getStatus());
        assertEquals(1, task.getConsecutiveRetryCount());
        assertEquals(fail1.plusMillis(60_000L), task.getNextRunAt());

        task = task.toBuilder().status(ScheduledTaskStatus.ACTIVE).currentExecutionId(9002L).build();
        Instant fail2 = Instant.parse("2026-11-27T10:02:30Z");
        assertEquals(ScheduledTaskSettlementPhase.RETRY_SCHEDULED, task.settleFailure("timeout 2", fail2));
        assertEquals(2, task.getConsecutiveRetryCount());
        // 不做指数退避：仍然是 +60_000ms
        assertEquals(fail2.plusMillis(60_000L), task.getNextRunAt());

        task = task.toBuilder().status(ScheduledTaskStatus.ACTIVE).currentExecutionId(9003L).build();
        Instant fail3 = Instant.parse("2026-11-27T10:04:00Z");
        assertEquals(ScheduledTaskSettlementPhase.FAILED, task.settleFailure("timeout 3", fail3));
        // 连续重试次数耗尽：归零，保持 ACTIVE 等下一正常周期（+600_000ms）
        assertEquals(0, task.getConsecutiveRetryCount());
        assertEquals(ScheduledTaskStatus.ACTIVE, task.getStatus());
        assertEquals(fail3.plusMillis(600_000L), task.getNextRunAt());
    }

    @Test
    void retryDelayRespectsLowerBoundOfFiveSeconds() {
        ScheduledTask task = newTask(10_000L, 1, 1, null);
        assertEquals(ScheduledTask.MIN_RETRY_DELAY_MS, task.computeRetryDelayMs(Instant.parse("2026-11-27T10:00:00Z")));
    }

    @Test
    void pausingWhileRunningKeepsTaskPausedAfterSettlement() {
        ScheduledTask task = newTask(600_000L, 10, 1, null);
        Instant now = Instant.parse("2026-11-27T10:00:20Z");
        task.pause(now);
        assertEquals(ScheduledTaskStatus.PAUSED, task.getStatus());

        task.settleSuccess(now.plusSeconds(10));
        assertEquals(ScheduledTaskStatus.PAUSED, task.getStatus());
        assertNull(task.getNextRunAt());
        assertEquals(1, task.getSuccessCount());
    }

    @Test
    void crashRecoveryMarksFailedAndKeepsScheduleActive() {
        ScheduledTask task = newTask(300_000L, 20, 0, null);
        Instant bootTime = Instant.parse("2026-11-27T10:10:00Z");

        ScheduledTaskSettlementPhase phase = task.settleFailure("应用异常重启，本次执行已中断", bootTime);

        assertEquals(ScheduledTaskSettlementPhase.FAILED, phase);
        assertEquals(ScheduledTaskStatus.ACTIVE, task.getStatus());
        assertEquals(ScheduledTaskRunStatus.FAILED, task.getLastRunStatus());
        assertEquals(bootTime.plusMillis(300_000L), task.getNextRunAt());
    }
}
