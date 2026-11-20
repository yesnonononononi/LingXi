package com.summit.dp.stats.domain.model;

/**
 * 某一天的活动计数（热力图的一个格子）。
 *
 * <p>{@code day} 是**用户本地时区**下的日历日，不是 UTC 日：库里的 create_time 存的是
 * UTC 墙钟，东八区 00:00–08:00 的活动换算成 UTC 属于前一天，直接用 UTC 日切天会让
 * 「今天」的格子提前一天亮。</p>
 *
 * <p>只表示有活动的天，计数为 0 的天不生成实例——补零是渲染层的事，
 * 后端产出 365 条零数据既无信息量又让前端无法区分「没活动」与「没数据」。</p>
 *
 * @param day   ISO 日期，形如 {@code 2026-01-03}
 * @param count 当天的活动次数，恒大于 0
 */
public record DailyActivityStat(String day, long count) {
}
