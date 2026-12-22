package com.summit.dp.workflow.domain.scheduled.model;

import java.time.Instant;

/**
 * 调度规范：下一次触发时间与失败重试窗口的<b>唯一</b>计算处。
 *
 * <p>引入原因：聚合根原先把 {@code intervalMs} 直接写进结算口径，六处顺延点各算一次
 * {@code end.plusMillis(intervalMs)}。加入 cron 后「间隔」不再是调度的唯一形态，
 * 若继续在聚合根里按类型分叉，每加一种调度方式都要改六处。因此所有时间推进收敛到本接口：
 * 聚合根只问「下一个点是什么」，不再认任何具体调度参数。</p>
 *
 * <p><b>{@link #nextAfter(Instant, CronTrigger)} 允许返回 {@code null}</b>：cron 表达式可能已无后续触发点
 * （例如只在 2 月 30 日触发的表达式），此时调用方必须结束任务 —— 留一个永不触发的
 * {@code ACTIVE} 任务会让它一直躺在扫描器里且用户看不出原因。</p>
 */
public sealed interface ScheduleSpec permits FixedIntervalSchedule, CronSchedule {

    /**
     * 重试窗口下限：短间隔 + 小百分比会算出过小延迟，直接把模型接口打爆。
     *
     * <p>放在接口上而不是各实现里：两种调度共用同一条下限，写两份必然漂移。</p>
     */
    long MIN_RETRY_DELAY_MS = 5_000L;

    /** 落库与外显的类型判别码。 */
    ScheduledTaskScheduleType type();

    /**
     * 参考时刻之后的下一次触发时间。
     *
     * @param reference 参考时刻（上一次完成时间、创建时刻或恢复时刻）
     * @param cron      cron 格点计算（固定间隔调度不使用）；由应用层注入
     * @return 下一个触发点；表达式已无后续触发点时返回 {@code null}
     */
    Instant nextAfter(Instant reference, CronTrigger cron);

    /**
     * 单次失败后的重试延迟（毫秒）：固定间隔按百分比缩放，cron 用固定短窗口且不越过下一个触发点。
     *
     * @param retryIntervalPercent 用户配置的重试窗口百分比（1-100）
     * @param reference            失败结算时刻
     * @param cron                 cron 格点计算（固定间隔调度不使用）
     */
    long retryDelayMs(int retryIntervalPercent, Instant reference, CronTrigger cron);
}
