package com.summit.dp.workflow.domain.scheduled.model;

/**
 * 定时任务调度状态枚举。
 */
public enum ScheduledTaskStatus {
    /** 激活等待下一次触发。 */
    ACTIVE,
    /** 正在执行一次运行（同一时刻同一任务只允许单飞）。 */
    RUNNING,
    /** 用户手动暂停（不再触发新的运行）。 */
    PAUSED,
    /** 已达到目标成功次数并自然完结。 */
    COMPLETED;

    public static ScheduledTaskStatus fromName(String raw) {
        if (raw == null || raw.isBlank()) {
            return ACTIVE;
        }
        return valueOf(raw.trim().toUpperCase());
    }
}
