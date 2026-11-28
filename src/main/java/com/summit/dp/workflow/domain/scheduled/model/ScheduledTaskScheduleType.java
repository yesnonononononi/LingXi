package com.summit.dp.workflow.domain.scheduled.model;

/**
 * 定时任务的调度类型判别码：落库列、对外视图与前端表单共用同一个值域。
 */
public enum ScheduledTaskScheduleType {

    /** 固定间隔：跑完歇 N 毫秒。 */
    FIXED_INTERVAL,

    /** cron 日历表达式：到点触发，与前一次跑多久无关。 */
    CRON;

    public static ScheduledTaskScheduleType fromName(String raw) {
        if (raw == null || raw.isBlank()) {
            return FIXED_INTERVAL;
        }
        try {
            return valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException unknown) {
            // 落库值异常时按固定间隔解释：历史行没有这一列，落到这里正是老数据的形态。
            return FIXED_INTERVAL;
        }
    }
}
