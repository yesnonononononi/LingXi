package com.summit.dp.stats.application.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.summit.dp.shared.config.PlainLongSerializer;

/**
 * 热力图的一个格子。
 *
 * <p><b>{@code tokens} 是 {@code long} 且必须挂 {@link PlainLongSerializer}</b>：
 * 本工程全局把 {@code Long} 序列化成 JSON <b>字符串</b>（为保住雪花 ID 的精度），
 * 而这里是统计量，前端要拿去比较、算分档、做紧凑记法，拿到 {@code "140000000"}
 * 就得处处 {@code Number()}。同时 {@code int} 也不行——单日上亿、全年数十亿，
 * 21 亿的上限在重度使用下会被击穿。</p>
 *
 * @param day    本地日历日，形如 {@code 2026-01-03}
 * @param tokens 当天合计 Token 用量
 */
public record DailyTokenUsagePointVO(String day,
                                     @JsonSerialize(using = PlainLongSerializer.class) long tokens) {
}
