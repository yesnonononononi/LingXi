package com.summit.dp.stats.application.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.summit.dp.shared.config.PlainLongSerializer;

/**
 * Token 累计用量的展示读数。
 *
 * <p><b>为什么不在这里给出「32.3亿」这种格式化串</b>：同一份数值在设置页、欢迎页、未来的
 * 独立统计页要按不同精度展示（亿 / 万 / 千分位），后端一旦固定格式，前端想改文案就得改接口。
 * 数值出口保持原样，格式化属于展示层。</p>
 *
 * <p><b>为什么每个 {@code long} 都挂 {@link PlainLongSerializer}</b>：本工程全局把
 * {@code Long} 序列化成字符串（防雪花 ID 丢精度），而这些都是统计量 —— 前端要拿去做
 * 除法与比较，拿到 {@code "3230000000"} 就得处处 {@code Number()}。</p>
 *
 * <p>{@code currentStreakDays} 与 {@code todayTokens} 是<b>读时修正过</b>的值：
 * 用户断档几天不会产生终态事件，库里存的状态会停在断档前，修正只能发生在读侧。</p>
 *
 * @param totalTokens       历史累计 token 总量（账单口径，删会话不回退）
 * @param inputTokens       历史累计输入 token
 * @param outputTokens      历史累计输出 token
 * @param cacheTokens       历史累计缓存命中 token
 * @param reasoningTokens   历史累计推理 token
 * @param turnCount         累计计入的轮次数
 * @param peakDailyTokens   单日最高 token 用量
 * @param todayTokens       今天已用 token（已按本地日修正）
 * @param longestTaskMillis 最长任务用时（毫秒）
 * @param longestStreakDays 最长连续使用天数
 * @param currentStreakDays 当前连续使用天数（已按本地日修正）
 * @param refreshedAt       快照生成时间（ISO-8601）；从未生成时为 {@code null}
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
                                  String refreshedAt) {
}
