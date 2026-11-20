package com.summit.dp.stats.application.vo;

/**
 * 热力图的一个格子。
 *
 * @param day   ISO 日期（用户本地时区），形如 {@code 2026-01-03}
 * @param count 当天活动次数
 */
public record DailyActivityPointVO(String day, long count) {
}
