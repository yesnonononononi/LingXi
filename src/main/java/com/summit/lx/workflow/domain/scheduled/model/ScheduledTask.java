package com.summit.lx.workflow.domain.scheduled.model;

import com.summit.lx.shared.model.AgentPermissionMode;
import lombok.Builder;
import lombok.Getter;

import java.time.Instant;
import java.util.List;

/**
 * 定时任务聚合根：封装调度配置、完成时间推进与连续重试结算口径。
 *
 * <p>核心口径：</p>
 * <ul>
 *   <li>下一次正常触发时间一律由 {@link ScheduleSpec#nextAfter(Instant, CronTrigger)} 给出：固定间隔是
 *       {@code lastFinishedAt + intervalMs}，cron 是「参考时刻之后的第一个日历格点」；</li>
 *   <li>单轮失败后若连续重试次数未达上限，则在 {@link ScheduleSpec#retryDelayMs(int, Instant, CronTrigger)}
 *       给出的短窗口后重试（不做退避，受 {@value ScheduleSpec#MIN_RETRY_DELAY_MS} ms 下限约束）；</li>
 *   <li>连续重试耗尽仍失败时：<b>归零 {@code consecutiveRetryCount}</b>，任务保持 {@code ACTIVE}
 *       等待下一正常周期，不因单次或局部失败永久停摆；</li>
 *   <li>调度规范宣称「没有下一次」时（cron 表达式已无后续格点）任务收为 {@code COMPLETED}，
 *       不留永不触发的 {@code ACTIVE} 任务。</li>
 * </ul>
 */
@Getter
@Builder(toBuilder = true)
public class ScheduledTask {

    /** 防止定时间隔较短 + 百分比很小时算出过小延迟打爆模型接口。 */
    public static final long MIN_RETRY_DELAY_MS = ScheduleSpec.MIN_RETRY_DELAY_MS;
    public static final long MIN_INTERVAL_MS = FixedIntervalSchedule.MIN_INTERVAL_MS;
    private static final int MAX_ERROR_LENGTH = 500;

    private final Long id;
    private String title;
    private String inputText;
    @Builder.Default
    private List<ScheduledTaskAttachment> attachments = List.of();
    private Long modelId;
    private Long agentId;
    private String cwd;
    @Builder.Default
    private AgentPermissionMode permissionMode = AgentPermissionMode.READ_ONLY_REVIEW;

    /** 调度规范：固定间隔或 cron，所有触发时间与重试窗口都由它计算。 */
    private final ScheduleSpec schedule;
    @Builder.Default
    private int retryIntervalPercent = 10;
    private Integer targetSuccessCount;
    private int successCount;
    private int maxConsecutiveRetries;
    private int consecutiveRetryCount;

    @Builder.Default
    private ScheduledTaskStatus status = ScheduledTaskStatus.ACTIVE;
    private Long currentExecutionId;
    private Long currentSessionId;
    private ScheduledTaskRunStatus lastRunStatus;
    private Long lastSessionId;
    private String lastError;

    private Instant nextRunAt;
    private Instant lastStartedAt;
    private Instant lastFinishedAt;
    private final Instant createdAt;
    private Instant updatedAt;

    /** 本刻是否有一次运行在途：执行态的<b>唯一</b>事实来源，不再借 {@code status} 表达。 */
    public boolean isRunning() {
        return currentExecutionId != null;
    }

    /** 计算单次失败后的重试延迟（不做指数退避）；口径由调度规范决定。 */
    public long computeRetryDelayMs(Instant reference, CronTrigger cron) {
        return schedule.retryDelayMs(retryIntervalPercent, reference, cron);
    }

    /** 成功结算：成功计数 +1、重试计数归零，达标则 COMPLETED，否则按调度规范推进。 */
    public ScheduledTaskSettlementPhase settleSuccess(Instant finishedAt, CronTrigger cron) {
        Instant end = finishedAt == null ? Instant.now() : finishedAt;
        this.successCount++;
        this.consecutiveRetryCount = 0;
        this.lastRunStatus = ScheduledTaskRunStatus.SUCCEEDED;
        this.lastError = null;
        if (this.currentSessionId != null) {
            this.lastSessionId = this.currentSessionId;
        }
        this.currentExecutionId = null;
        this.currentSessionId = null;
        this.lastFinishedAt = end;
        this.updatedAt = end;

        if (targetSuccessCount != null && this.successCount >= targetSuccessCount) {
            this.status = ScheduledTaskStatus.COMPLETED;
            this.nextRunAt = null;
        } else if (this.status != ScheduledTaskStatus.PAUSED) {
            this.status = ScheduledTaskStatus.ACTIVE;
            advanceOrComplete(end, cron);
        } else {
            this.nextRunAt = null;
        }
        return ScheduledTaskSettlementPhase.SUCCEEDED;
    }

    /**
     * 失败结算（含启动失败与运行中异常/崩溃收口）：
     * 若未超连续重试上限则进入短窗口重试（返回 {@code RETRY_SCHEDULED}）；
     * 若已耗尽则归零连续重试计数并等待下一正常周期（返回 {@code FAILED}）。
     */
    public ScheduledTaskSettlementPhase settleFailure(String error, Instant finishedAt, CronTrigger cron) {
        Instant end = finishedAt == null ? Instant.now() : finishedAt;
        this.lastRunStatus = ScheduledTaskRunStatus.FAILED;
        this.lastError = truncateError(error);
        if (this.currentSessionId != null) {
            this.lastSessionId = this.currentSessionId;
        }
        this.currentExecutionId = null;
        this.currentSessionId = null;
        this.lastFinishedAt = end;
        this.updatedAt = end;

        if (this.status == ScheduledTaskStatus.PAUSED) {
            this.consecutiveRetryCount = 0;
            this.nextRunAt = null;
            return ScheduledTaskSettlementPhase.FAILED;
        }
        if (this.consecutiveRetryCount < this.maxConsecutiveRetries) {
            this.consecutiveRetryCount++;
            this.status = ScheduledTaskStatus.ACTIVE;
            this.nextRunAt = end.plusMillis(computeRetryDelayMs(end, cron));
            return ScheduledTaskSettlementPhase.RETRY_SCHEDULED;
        }
        // 连续重试次数已达上限：归零后保持 ACTIVE 等下一正常周期继续工作。
        this.consecutiveRetryCount = 0;
        this.status = ScheduledTaskStatus.ACTIVE;
        advanceOrComplete(end, cron);
        return ScheduledTaskSettlementPhase.FAILED;
    }

    /** 用户主动取消本次运行：归零连续重试计数并按调度规范等下一周期，不触发失败重试。 */
    public ScheduledTaskSettlementPhase settleCancelled(Instant finishedAt, CronTrigger cron) {
        Instant end = finishedAt == null ? Instant.now() : finishedAt;
        this.consecutiveRetryCount = 0;
        this.lastRunStatus = ScheduledTaskRunStatus.CANCELLED;
        this.lastError = null;
        if (this.currentSessionId != null) {
            this.lastSessionId = this.currentSessionId;
        }
        this.currentExecutionId = null;
        this.currentSessionId = null;
        this.lastFinishedAt = end;
        this.updatedAt = end;

        if (this.status != ScheduledTaskStatus.PAUSED) {
            this.status = ScheduledTaskStatus.ACTIVE;
            advanceOrComplete(end, cron);
        } else {
            this.nextRunAt = null;
        }
        return ScheduledTaskSettlementPhase.CANCELLED;
    }

    /** 暂停后续调度；若当前正在 RUNNING 则允许本轮跑完，结算时会保留 PAUSED 态。 */
    public void pause(Instant now) {
        if (this.status == ScheduledTaskStatus.COMPLETED) {
            return;
        }
        this.status = ScheduledTaskStatus.PAUSED;
        this.nextRunAt = null;
        this.updatedAt = now == null ? Instant.now() : now;
    }

    /** 恢复调度：若已达目标成功次数仍回到 COMPLETED，否则激活并设置下次运行时间。 */
    public void resume(Instant now, boolean runImmediately, CronTrigger cron) {
        Instant ts = now == null ? Instant.now() : now;
        this.updatedAt = ts;
        if (targetSuccessCount != null && this.successCount >= targetSuccessCount) {
            this.status = ScheduledTaskStatus.COMPLETED;
            this.nextRunAt = null;
            return;
        }
        this.consecutiveRetryCount = 0;
        this.status = ScheduledTaskStatus.ACTIVE;
        if (runImmediately) {
            this.nextRunAt = ts;
        } else {
            advanceOrComplete(ts, cron);
        }
    }

    /**
     * 推进到参考时刻之后的下一个触发点。
     *
     * <p>调度规范返回 {@code null} 表示「表达式已无后续触发点」，此时任务直接收为
     * {@code COMPLETED}：留着 {@code ACTIVE} + {@code nextRunAt=null} 会让任务永远不被扫到，
     * 用户面对一个「等待中但永不运行」的任务无从判断。
     */
    private void advanceOrComplete(Instant reference, CronTrigger cron) {
        Instant next = schedule.nextAfter(reference, cron);
        this.nextRunAt = next;
        if (next == null) {
            this.status = ScheduledTaskStatus.COMPLETED;
        }
    }

    private static String truncateError(String error) {
        if (error == null || error.isBlank()) {
            return null;
        }
        String clean = error.strip();
        return clean.length() <= MAX_ERROR_LENGTH ? clean : clean.substring(0, MAX_ERROR_LENGTH);
    }
}
