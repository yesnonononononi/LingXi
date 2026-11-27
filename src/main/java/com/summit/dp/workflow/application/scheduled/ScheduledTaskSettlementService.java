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

/**
 * 定时任务结算与崩溃恢复服务：统一维护状态回写、重算下次执行时间与全局 SSE 通知发布。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ScheduledTaskSettlementService {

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

    /** 正常完成结算：幂等核对 {@code currentExecutionId}，防止重复结算。 */
    @Transactional(rollbackFor = Exception.class)
    public void settleSuccess(long taskId, long executionId, Instant finishedAt) {
        String execText = Long.toString(executionId);
        tracker.unregister(execText);
        ScheduledTask task = repository.findById(taskId).orElse(null);
        if (task == null || !Objects.equals(task.getCurrentExecutionId(), executionId)) {
            return;
        }
        Long sessionId = task.getCurrentSessionId();
        String phase = task.settleSuccess(finishedAt);
        repository.update(task);
        String summary = task.getStatus() == ScheduledTaskStatus.COMPLETED
                ? "已达成目标成功次数（" + task.getSuccessCount() + " 次），任务结束"
                : "执行成功（累计成功 " + task.getSuccessCount() + " 次）";
        publishPhase(task, sessionId, execText, phase, summary, task.getLastFinishedAt());
    }

    /** 失败结算（含启动失败与执行异常）：未超连续重试次数则进入短窗口重试，否则归零重试并等待下周期。 */
    @Transactional(rollbackFor = Exception.class)
    public void settleFailure(long taskId, long executionId, String error, Instant finishedAt) {
        String execText = Long.toString(executionId);
        tracker.unregister(execText);
        ScheduledTask task = repository.findById(taskId).orElse(null);
        if (task == null || !Objects.equals(task.getCurrentExecutionId(), executionId)) {
            return;
        }
        Long sessionId = task.getCurrentSessionId();
        String phase = task.settleFailure(error, finishedAt);
        repository.update(task);
        String summary = buildFailureSummary(task, phase, error);
        publishPhase(task, sessionId, execText, phase, summary, task.getLastFinishedAt());
    }

    /** 抢占执行权前就失败（如创建会话阶段工作空间已失效）：推进 {@code nextRunAt} 防止 5s 死循环刷错。 */
    @Transactional(rollbackFor = Exception.class)
    public void recordPreClaimFailure(long taskId, String error, Instant finishedAt) {
        ScheduledTask task = repository.findById(taskId).orElse(null);
        if (task == null || task.getStatus() != ScheduledTaskStatus.ACTIVE) {
            return;
        }
        String phase = task.settleFailure(error, finishedAt);
        repository.update(task);
        publishPhase(task, task.getLastSessionId(), "preclaim", phase,
                buildFailureSummary(task, phase, error), task.getLastFinishedAt());
    }

    /** 取消结算：用户手动停止时不触发重试，重置连续重试计数并按完成时间顺延下周期。 */
    @Transactional(rollbackFor = Exception.class)
    public void settleCancelled(long taskId, long executionId, Instant finishedAt) {
        String execText = Long.toString(executionId);
        tracker.unregister(execText);
        ScheduledTask task = repository.findById(taskId).orElse(null);
        if (task == null || !Objects.equals(task.getCurrentExecutionId(), executionId)) {
            return;
        }
        Long sessionId = task.getCurrentSessionId();
        String phase = task.settleCancelled(finishedAt);
        repository.update(task);
        publishPhase(task, sessionId, execText, phase, "定时任务已被手动停止", task.getLastFinishedAt());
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
        if (task.getCurrentExecutionId() != null) {
            tracker.unregister(Long.toString(task.getCurrentExecutionId()));
        }
        task.settleFailure("应用异常重启，本次执行已中断", now);
        repository.update(task);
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
}
