package com.summit.dp.stats.application.vo;

/**
 * 热力图的一个格子。
 *
 * <p>{@code count} 故意用 {@code int} 而不是 {@code long}：本工程把 {@code Long} 序列化成
 * JSON <b>字符串</b>（为了保住雪花 ID 的精度），计数一旦跟着走这条路，前端拿到的就是
 * {@code "27"} 而不是 {@code 27}，每次比较都得隐式转换——那种「碰巧能跑」的代码最难查。
 * 一天之内的活动次数不可能接近 {@code Integer.MAX_VALUE}，用 int 既如实又省事。</p>
 *
 * @param day   ISO 日期（用户本地时区），形如 {@code 2026-01-03}
 * @param count 当天活动次数
 */
public record DailyActivityPointVO(String day, int count) {
}
