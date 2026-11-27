package com.summit.dp.workflow.application.scheduled;

import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 活跃定时任务执行追踪器：维护当前进程内运行中的 {@code executionId -> taskId} 映射。
 *
 * <p>普通交互会话绝不登记到这里，使得轮次后置监听与挂起保护监听能以 O(1) 成本零查库过滤。</p>
 */
@Component
public class ScheduledTaskExecutionTracker {

    private final Map<String, Long> activeExecutions = new ConcurrentHashMap<>();

    public void register(String executionId, long taskId) {
        if (executionId == null || executionId.isBlank()) {
            return;
        }
        activeExecutions.put(executionId, taskId);
    }

    public Long taskIdOf(String executionId) {
        if (executionId == null || executionId.isBlank()) {
            return null;
        }
        return activeExecutions.get(executionId);
    }

    public boolean isTracked(String executionId) {
        return executionId != null && activeExecutions.containsKey(executionId);
    }

    public void unregister(String executionId) {
        if (executionId == null || executionId.isBlank()) {
            return;
        }
        activeExecutions.remove(executionId);
    }
}
