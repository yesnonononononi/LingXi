package com.summit.dp.workflow.infrastructure.listener.scheduled;

import com.summit.core.conversation.event.ExecutionSuspendedEvent;
import com.summit.core.runtime.RuntimeListener;
import com.summit.core.runtime.loop.ExecutionControl;
import com.summit.dp.workflow.application.scheduled.ScheduledTaskExecutionTracker;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * 无人值守定时任务挂起兜底拦截：一旦发现定时任务执行意外进入 {@code SUSPENDED}，
 * 立即请求取消，避免无人值守任务永久卡死在挂起态。
 *
 * <p><b>为什么 {@code ExecutionControl} 走 {@link ObjectProvider} 延迟解析</b>：运行监听链在
 * 容器启动早期就被装配，而 {@code ExecutionControl} 依赖同一条监听链，构造期直接注入会成环。
 * 拿不到时不抛异常（抛了会让整个运行监听链装配失败），只放弃本次兜底 —— 该执行的挂起状态
 * 由重启时的启动收尸（{@code ScheduledTaskStartupReaper}）收口，任务不会永久停摆。</p>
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
        // 只认执行追踪器：事件元数据只带会话/轮次归属，不含运行属性（UNATTENDED 在 runtimeParameters 里），
        // 而 tracker 在抢占成功、提交执行之前就已登记，覆盖定时任务执行的整个生命周期。
        if (!tracker.isTracked(event.executionId())) {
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
