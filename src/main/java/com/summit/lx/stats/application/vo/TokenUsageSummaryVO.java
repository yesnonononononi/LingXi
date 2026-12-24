package com.summit.lx.stats.application.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.summit.lx.shared.config.PlainLongSerializer;

/**
 * Token 累计用量的展示读数。
 *
 * <p><b>为什么不在这里给出「32.3亿」这种格式化串</b>：同一份数值在设置页、欢迎页、统计页要按
 * 不同精度展示（亿 / 万 / 千分位），后端一旦固定格式，前端想改文案就得改接口。
 * 数值出口保持原样，格式化属于展示层。</p>
 *
 * <p><b>为什么每个 {@code long} 都挂 {@link PlainLongSerializer}</b>：本工程全局把
 * {@code Long} 序列化成字符串（防雪花 ID 丢精度），而这些都是统计量 —— 前端要拿去做
 * 除法与比较，拿到 {@code "3230000000"} 就得处处 {@code Number()}。</p>
 *
 * <p>{@code currentStreakDays} / {@code todayTokens} / {@code alertTriggered} 都是按
 * <b>生效口径</b>（{@code includeAutomation} + {@code effectiveTimeZone}）算出来的读时结果：
 * 换口径只换这一次请求的读数，账本本身分毫不动。</p>
 *
 * @param totalTokens                历史累计 token 总量（账单口径，删会话不回退）
 * @param inputTokens                历史累计输入 token
 * @param outputTokens               历史累计输出 token
 * @param cacheTokens                历史累计缓存命中 token
 * @param reasoningTokens            历史累计推理 token
 * @param turnCount                  累计计入的轮次数
 * @param peakDailyTokens            单日最高 token 用量（全历史，不限当年）
 * @param todayTokens                今天已用 token（生效时区的本地日）
 * @param longestTaskMillis          最长任务用时（毫秒）
 * @param longestStreakDays          最长连续使用天数
 * @param currentStreakDays          当前连续使用天数（今日未用则从昨日回溯）
 * @param refreshedAt                最近一次结算时刻（ISO-8601）；从未结算时为 {@code null}
 * @param alertTriggered             今日用量是否已达到提醒阈值（开关关闭或阈值为 0 时恒为 false）
 * @param dailyAlertThresholdTokens  生效的单日提醒阈值（token）
 * @param effectiveTimeZone          生效业务时区的 ID（如 {@code Asia/Shanghai}）
 */
public record TokenUsageSummaryVO(@JsonSerialize(using = PlainLongSerializer.class) long totalTokens,
                                  @JsonSerialize(using = PlainLongSerializer.class) long inputTokens,
                                  @JsonSerialize(using = PlainLongSerializer.class) long outputTokens,
                                  @JsonSerialize(using = PlainLongSerializer.class) long cacheTokens,
                                  @JsonSerialize(using = PlainLongSerializer.class) long reasoningTokens,
                                  @JsonSerialize(using = PlainLongSerializer.class) long turnCount,
                                  @JsonSerialize(using = PlainLongSerializer.class) long peakDailyTokens,
                                  @JsonSerialize(using = PlainLongSerializer.class) long todayTokens,
                                  @JsonSerialize(using = PlainLongSerializer.class) long longestTaskMillis,
                                  @JsonSerialize(using = PlainLongSerializer.class) long longestStreakDays,
                                  @JsonSerialize(using = PlainLongSerializer.class) long currentStreakDays,
                                  String refreshedAt,
                                  boolean alertTriggered,
                                  @JsonSerialize(using = PlainLongSerializer.class) long dailyAlertThresholdTokens,
                                  String effectiveTimeZone) {
}
