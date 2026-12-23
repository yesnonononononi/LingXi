package com.summit.lx.stats.application.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.summit.lx.shared.config.PlainLongSerializer;

/**
 * 用量分布的一项。
 *
 * <p>合成项（未知模型 / 未绑定工作区 / 其他）的 {@code label} 为 {@code null}，
 * 前端按 {@code key}（{@code UNKNOWN} / {@code UNBOUND} / {@code OTHER}）映射文案。</p>
 *
 * @param key            分组键
 * @param label          展示名；合成项为 {@code null}
 * @param secondaryLabel 次要说明（工作区项给规范化目录）；模型项为 {@code null}
 * @param totalTokens    该组 token 总量
 * @param inputTokens    该组输入 token
 * @param outputTokens   该组输出 token
 * @param cacheTokens    该组缓存命中 token
 * @param turnCount      该组轮次数
 * @param shareRatio     占窗口内总量的比例（0~1）
 * @param cacheHitRate   缓存命中率（0~1）
 */
public record TokenUsageBreakdownItemVO(String key,
                                        String label,
                                        String secondaryLabel,
                                        @JsonSerialize(using = PlainLongSerializer.class) long totalTokens,
                                        @JsonSerialize(using = PlainLongSerializer.class) long inputTokens,
                                        @JsonSerialize(using = PlainLongSerializer.class) long outputTokens,
                                        @JsonSerialize(using = PlainLongSerializer.class) long cacheTokens,
                                        @JsonSerialize(using = PlainLongSerializer.class) long turnCount,
                                        double shareRatio,
                                        double cacheHitRate) {

    /** 领域项 → 视图项。 */
    public static TokenUsageBreakdownItemVO of(
            com.summit.lx.stats.domain.model.TokenUsageBreakdownItem item) {
        return new TokenUsageBreakdownItemVO(item.key(), item.label(), item.secondaryLabel(),
                item.totalTokens(), item.inputTokens(), item.outputTokens(), item.cacheTokens(),
                item.turnCount(), item.shareRatio(), item.cacheHitRate());
    }
}
