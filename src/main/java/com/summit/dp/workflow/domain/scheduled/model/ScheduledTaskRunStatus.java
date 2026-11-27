package com.summit.dp.workflow.domain.scheduled.model;

/**
 * 定时任务最近一次运行的终态快照。
 */
public enum ScheduledTaskRunStatus {
    SUCCEEDED,
    FAILED,
    CANCELLED;

    public static ScheduledTaskRunStatus fromName(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return valueOf(raw.trim().toUpperCase());
    }
}
