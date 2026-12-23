package com.summit.dp.stats.domain.model;

/**
 * 用量分布的一项：一个分组键的用量、占比与缓存命中率。
 *
 * <p>三种「合成项」的 {@code label} 恒为 {@code null} —— {@code key} 是固定标识
 * （{@code UNKNOWN} 未知模型 / {@code UNBOUND} 未绑定工作区 / {@code OTHER} 长尾收口），
 * 展示文案属于前端 i18n，后端不产出中文。</p>
 *
 * @param key            分组键（模型名 / 工作区目录 / 固定合成标识）
 * @param label          展示名；合成项为 {@code null}
 * @param secondaryLabel 次要说明（工作区项给原始目录）；模型项为 {@code null}
 * @param totalTokens    该组 token 总量
 * @param inputTokens    该组输入 token
 * @param outputTokens   该组输出 token
 * @param cacheTokens    该组缓存命中 token
 * @param turnCount      该组轮次数
 * @param shareRatio     占窗口内总量的比例（0~1）
 * @param cacheHitRate   缓存命中率（0~1）
 */
public record TokenUsageBreakdownItem(String key,
                                      String label,
                                      String secondaryLabel,
                                      long totalTokens,
                                      long inputTokens,
                                      long outputTokens,
                                      long cacheTokens,
                                      long turnCount,
                                      double shareRatio,
                                      double cacheHitRate) {
}
