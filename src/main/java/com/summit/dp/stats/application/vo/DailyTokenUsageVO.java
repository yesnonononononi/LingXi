package com.summit.dp.stats.application.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.summit.dp.shared.config.PlainLongSerializer;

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
 * <p><b>没有时区参数</b>：本口径的切天发生在结算时（把 {@code completed_at} 换成用户本地日
 * 再写进 {@code token_usage_ledger.stat_day}），查询侧只是按字符串范围读，没有可以传的时区。
 * 硬加一个 {@code tzOffsetMinutes} 会让调用方以为它生效，而实际上改它只会改缓存键。</p>
 *
 * <p><b>没有口径参数</b>：这里是 Token 用量，且只有这一档。参数化一个唯一值等于给
 * 「传错」留接口。</p>
 *
 * @param year            窗口所属年份（用户本地时区口径）
 * @param totalTokens     窗口内合计 Token 用量
 * @param maxDailyTokens  单日最高 Token 用量；窗口内无用量时为 0
 * @param days            有用量的天，按日期升序
 */
public record DailyTokenUsageVO(int year,
                                @JsonSerialize(using = PlainLongSerializer.class) long totalTokens,
                                @JsonSerialize(using = PlainLongSerializer.class) long maxDailyTokens,
                                List<DailyTokenUsagePointVO> days) {
}
