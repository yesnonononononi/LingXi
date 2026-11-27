package com.summit.dp.workflow.application.scheduled;

import com.summit.dp.shared.event.ScheduledTaskNotificationEvent;
import com.summit.dp.workflow.domain.scheduled.model.ScheduledTask;
import com.summit.dp.workflow.domain.scheduled.model.ScheduledTaskStatus;
import com.summit.dp.workflow.domain.scheduled.repo.ScheduledTaskRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Objects;
import java.util.function.BiFunction;

/**
 * 定时任务结算与崩溃恢复服务：统一维护状态回写、重算下次执行时间与全局 SSE 通知发布。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ScheduledTaskSettlementService {

    /** 结算条件写冲突后的重读次数上限：冲突来自用户暂停/编辑，收敛极快，不需要长时间自旋。 */
    private static final int SETTLE_MAX_ATTEMPTS = 3;

    private final ScheduledTaskRepository repository;
    private final ScheduledTaskExecutionTracker tracker;
    private final ApplicationEventPublisher events;

    /** 发布任务开始通知（在抢占成功且事务提交后调用）。 */
    public void notifyStarted(ScheduledTask task, long executionId, long sessionId, Instant startedAt) {
        String execText = Long.toString(executionId);
        events.publishEvent(new ScheduledTaskNotificationEvent(
                task.getId() + ":" + execText + ":STARTED",
                task.getId(),
                displayTitle(task),
                sessionId,
                execText,
                "STARTED",
                "定时任务开始执行",
                task.getNextRunAt(),
                (startedAt == null ? Instant.now() : startedAt).toEpochMilli()
        ));
    }

    /** 正常完成结算：条件写回，窗口内被并发修改（用户暂停等）则重读重算。 */
    @Transactional(rollbackFor = Exception.class)
    public void settleSuccess(long taskId, long executionId, Instant finishedAt) {
        SettleOutcome outcome = settle(taskId, executionId, finishedAt, ScheduledTask::settleSuccess);
        if (outcome == null) {
            return;
        }
        ScheduledTask task = outcome.task();
        String summary = task.getStatus() == ScheduledTaskStatus.COMPLETED
                ? "已达成目标成功次数（" + task.getSuccessCount() + " 次），任务结束"
                : "执行成功（累计成功 " + task.getSuccessCount() + " 次）";
        publishPhase(task, outcome.sessionId(), Long.toString(executionId), outcome.phase(), summary,
                task.getLastFinishedAt());
    }

    /** 失败结算（含启动失败与执行异常）：未超连续重试次数则进入短窗口重试，否则归零重试并等待下周期。 */
    @Transactional(rollbackFor = Exception.class)
    public void settleFailure(long taskId, long executionId, String error, Instant finishedAt) {
        SettleOutcome outcome = settle(taskId, executionId, finishedAt,
                (task, finished) -> task.settleFailure(error, finished));
        if (outcome == null) {
            return;
        }
        ScheduledTask task = outcome.task();
        publishPhase(task, outcome.sessionId(), Long.toString(executionId), outcome.phase(),
                buildFailureSummary(task, outcome.phase(), error), task.getLastFinishedAt());
    }

    /**
     * 结算主流程：读 → 迁移 → 条件写回 → 失败则重读重算。
     *
     * <p>为什么不能直接 {@code update}：结算是「读快照 → 算新态 → 写全行」三段，中间任何一次
     * 用户暂停或另一条结算提交都会被旧快照覆盖 —— 用户的暂停就白点了。条件写把这段窗口暴露成
     * 一个返回值，冲突时重读重算即可收敛，不需要乐观锁列。</p>
     *
     * @return 成功写回时的结算结果；任务已不属于本次执行或连续冲突时返回 {@code null}
     */
    private SettleOutcome settle(long taskId, long executionId, Instant finishedAt,
                                 BiFunction<ScheduledTask, Instant, String> transition) {
        tracker.unregister(Long.toString(executionId));
        for (int attempt = 1; attempt <= SETTLE_MAX_ATTEMPTS; attempt++) {
            ScheduledTask task = repository.findById(taskId).orElse(null);
            if (task == null || !Objects.equals(task.getCurrentExecutionId(), executionId)) {
                return null;
            }
            Long sessionId = task.getCurrentSessionId();
            ScheduledTaskStatus expectedStatus = task.getStatus();
            String phase = transition.apply(task, finishedAt);
            if (repository.applySettlement(taskId, executionId, expectedStatus, task)) {
                return new SettleOutcome(task, phase, sessionId);
            }
        }
        log.warn("定时任务结算连续 {} 次被并发修改，放弃本轮回写: taskId={}, executionId={}",
                SETTLE_MAX_ATTEMPTS, taskId, executionId);
        return null;
    }

    /** 抢占执行权前就失败（如创建会话阶段工作空间已失效）：推进 {@code nextRunAt} 防止 5s 死循环刷错。 */
    @Transactional(rollbackFor = Exception.class)
    public void recordPreClaimFailure(long taskId, String error, Instant finishedAt) {
        for (int attempt = 1; attempt <= SETTLE_MAX_ATTEMPTS; attempt++) {
            ScheduledTask task = repository.findById(taskId).orElse(null);
            if (task == null || task.getStatus() != ScheduledTaskStatus.ACTIVE) {
                return;
            }
            Long expectedExecutionId = task.getCurrentExecutionId();
            String phase = task.settleFailure(error, finishedAt);
            if (repository.applySettlement(taskId, expectedExecutionId, ScheduledTaskStatus.ACTIVE, task)) {
                publishPhase(task, task.getLastSessionId(), "preclaim", phase,
                        buildFailureSummary(task, phase, error), task.getLastFinishedAt());
                return;
            }
        }
        log.warn("定时任务抢占前失败结算被并发修改，放弃回写: taskId={}", taskId);
    }

    /** 取消结算：用户手动停止时不触发重试，重置连续重试计数并按完成时间顺延下周期。 */
    @Transactional(rollbackFor = Exception.class)
    public void settleCancelled(long taskId, long executionId, Instant finishedAt) {
        SettleOutcome outcome = settle(taskId, executionId, finishedAt, ScheduledTask::settleCancelled);
        if (outcome == null) {
            return;
        }
        publishPhase(outcome.task(), outcome.sessionId(), Long.toString(executionId), outcome.phase(),
                "定时任务已被手动停止", outcome.task().getLastFinishedAt());
    }

    /**
     * 启动崩溃收口：将遗留在 {@code RUNNING} 的任务本轮记为 FAILED 并重算 {@code nextRunAt}，
     * 恢复 {@code ACTIVE} 让调度器照常工作，不因崩溃拖死整个定时调度体系。
     */
    @Transactional(rollbackFor = Exception.class)
    public void recoverCrash(long taskId, Instant now) {
        ScheduledTask task = repository.findById(taskId).orElse(null);
        if (task == null || task.getStatus() != ScheduledTaskStatus.RUNNING) {
            return;
        }
        Long expectedExecutionId = task.getCurrentExecutionId();
        if (expectedExecutionId != null) {
            tracker.unregister(Long.toString(expectedExecutionId));
        }
        task.settleFailure("应用异常重启，本次执行已中断", now);
        if (!repository.applySettlement(taskId, expectedExecutionId, ScheduledTaskStatus.RUNNING, task)) {
            log.warn("定时任务崩溃收口期间被并发修改，跳过本条: taskId={}", taskId);
            return;
        }
        log.info("定时任务崩溃收口并恢复调度: taskId={}, nextRunAt={}", taskId, task.getNextRunAt());
    }

    private void publishPhase(ScheduledTask task, Long sessionId, String executionId,
                              String phase, String summary, Instant timestamp) {
        events.publishEvent(new ScheduledTaskNotificationEvent(
                task.getId() + ":" + executionId + ":" + phase,
                task.getId(),
                displayTitle(task),
                sessionId,
                executionId,
                phase,
                summary,
                task.getNextRunAt(),
                (timestamp == null ? Instant.now() : timestamp).toEpochMilli()
        ));
    }

    private static String buildFailureSummary(ScheduledTask task, String phase, String error) {
        String reason = (error == null || error.isBlank()) ? "执行异常" : error.strip();
        if ("RETRY_SCHEDULED".equals(phase)) {
            return "执行失败，将进行第 " + task.getConsecutiveRetryCount() + "/"
                    + task.getMaxConsecutiveRetries() + " 次重试：" + reason;
        }
        return "执行失败：" + reason;
    }

    private static String displayTitle(ScheduledTask task) {
        if (task.getTitle() != null && !task.getTitle().isBlank()) {
            return task.getTitle();
        }
        String input = task.getInputText();
        if (input == null || input.isBlank()) {
            return "定时任务 #" + task.getId();
        }
        String trimmed = input.strip();
        return trimmed.length() <= 24 ? trimmed : trimmed.substring(0, 24) + "…";
    }

    /** 一次结算的结果：迁移后的聚合、阶段与结算前捕获的会话（结算已把聚合上的会话清空）。 */
    private record SettleOutcome(ScheduledTask task, String phase, Long sessionId) {
    }
}
