package com.summit.dp.workflow.infrastructure.listener.scheduled;

import com.summit.core.conversation.event.ExecutionSuspendedEvent;
import com.summit.core.runtime.RuntimeListener;
import com.summit.core.runtime.loop.ExecutionControl;
import com.summit.dp.execution.ExecutionAttributes;
import com.summit.dp.workflow.application.scheduled.ScheduledTaskExecutionTracker;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * 无人值守定时任务挂起兜底拦截：一旦发现定时任务执行意外进入 {@code SUSPENDED}，
 * 立即请求取消，避免无人值守任务永久卡死在挂起态。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ScheduledTaskSuspensionGuardListener implements RuntimeListener {

    private final ScheduledTaskExecutionTracker tracker;
    private final ObjectProvider<ExecutionControl> executionControls;

    @Override
    public int order() {
        return -500;
    }

    @Override
    public void onExecutionSuspended(ExecutionSuspendedEvent event) {
        if (event == null || event.executionId() == null) {
            return;
        }
        boolean unattended = ExecutionAttributes.isUnattended(event.eventMetaData())
                || tracker.isTracked(event.executionId());
        if (!unattended) {
            return;
        }
        ExecutionControl executionControl = executionControls.getIfAvailable();
        if (executionControl == null) {
            log.warn("检测到定时任务执行意外挂起，但 ExecutionControl 不可用，跳过自动取消: executionId={}",
                    event.executionId());
            return;
        }
        log.warn("检测到定时任务执行意外挂起，强制取消收口: executionId={}", event.executionId());
        try {
            executionControl.cancel(event.executionId());
        } catch (IllegalStateException alreadyExited) {
            log.debug("强制取消定时任务挂起时执行已退出: executionId={}", event.executionId());
        }
    }
}
