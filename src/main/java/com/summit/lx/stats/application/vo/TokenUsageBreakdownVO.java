package com.summit.lx.stats.application.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.summit.lx.shared.config.PlainLongSerializer;
import com.summit.lx.stats.domain.model.TokenUsageBreakdown;

import java.util.List;

/**
 * 用量分布（按模型或按工作区）。
 *
 * <p>{@code totalTokens} 是窗口内（按当前自动化口径）的总量，各项 {@code shareRatio} 的分母，
 * 因此各项之和恒为 100%。</p>
 *
 * @param groupBy     分组维度：{@code MODEL} / {@code WORKSPACE}
 * @param range       时间窗口：{@code 7D} / {@code 30D} / {@code ALL}
 * @param totalTokens 窗口内总量
 * @param items       分组明细（按用量降序，长尾收口为一项 {@code OTHER}）
 */
public record TokenUsageBreakdownVO(String groupBy,
                                    String range,
                                    @JsonSerialize(using = PlainLongSerializer.class) long totalTokens,
                                    List<TokenUsageBreakdownItemVO> items) {

    /** 领域结果 → 视图对象。 */
    public static TokenUsageBreakdownVO of(TokenUsageBreakdown breakdown) {
        return new TokenUsageBreakdownVO(breakdown.groupBy().name(), breakdown.range().code(),
                breakdown.totalTokens(),
                breakdown.items().stream().map(TokenUsageBreakdownItemVO::of).toList());
    }
}
