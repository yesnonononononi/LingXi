package com.summit.dp.workflow.domain.scheduled.model;

/**
 * 定时任务调度状态：只表达<b>调度生命周期</b>。
 *
 * <p>「此刻是否正在执行」不在这里 —— 它等价于 {@code currentExecutionId != null}，
 * 由 {@link ScheduledTask#isRunning()} 表达。两者拆开的原因是「暂停」与「本轮跑完」
 * 可以同时成立：用户暂停后本轮继续跑到结束，状态保持 {@code PAUSED} 而执行仍在进行。
 * 把执行态塞进本枚举会迫使它们互斥，每个结算分支都要额外保态判断。</p>
 */
public enum ScheduledTaskStatus {
    /** 激活等待下一次触发。 */
    ACTIVE,
    /** 用户手动暂停（不再触发新的运行，允许在跑的那一轮跑完）。 */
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
