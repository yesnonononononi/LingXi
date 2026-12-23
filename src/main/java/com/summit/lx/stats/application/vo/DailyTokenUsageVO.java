package com.summit.lx.stats.application.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.summit.lx.shared.config.PlainLongSerializer;

import java.util.List;

/**
 * 一年的每日 Token 用量（热力图的数据源）。
 *
 * <p>{@code days} 只含有实际用量的天（稀疏）。前端按它补零并排格子——后端补零会让
 * 「这天没用」与「这天超出查询范围」变成同一种形状，前端再也分不开。</p>
 *
 * <p>{@code totalTokens} 与 {@code maxDailyTokens} 由后端一次算好：分档阈值和顶部的合计
 * 必须来自同一批数据，否则前端再算一遍就多了一份可能与列表不一致的口径。</p>
 *
 * <p><b>切天在读侧按业务时区做</b>：账本存 UTC 终态时刻，因此「这是哪一天」由请求带的
 * （或缺省读配置的）时区决定；窗口是自然年而不是滑动 12 个月，热力图的横轴是日历月。</p>
 *
 * @param year           窗口所属年份
 * @param totalTokens    窗口内合计 Token 用量
 * @param maxDailyTokens 单日最高 Token 用量；窗口内无用量时为 0
 * @param days           有用量的天，按日期升序
 */
public record DailyTokenUsageVO(int year,
                                @JsonSerialize(using = PlainLongSerializer.class) long totalTokens,
                                @JsonSerialize(using = PlainLongSerializer.class) long maxDailyTokens,
                                List<DailyTokenUsagePointVO> days) {
}
