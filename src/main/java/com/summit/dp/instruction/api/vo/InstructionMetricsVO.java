package com.summit.dp.instruction.api.vo;

import lombok.Builder;

import java.util.List;

/**
 * 指令预测的质量快照：按「提示词口径版本」分桶，不同版本不可混算。
 *
 * <p>基线读数的唯一入口。调上下文之前先看这里，改完再看一次 —— 没有这组数字，
 * 「投喂更多上下文是否更准」就只能靠感觉。</p>
 */
@Builder
public record InstructionMetricsVO(int sampleLimit, List<VersionMetricsVO> buckets) {

    /**
     * 单个口径版本的指标。
     *
     * @param total         该版本的预测条数
     * @param accepted      被 Tab 采纳的条数（弱信号：用户没点 Tab 不代表预测错）
     * @param acceptRate    accepted / total
     * @param evaluated     能对上「下一轮真实输入」的条数，只有这部分能算隐性命中
     * @param prefixHitRate 归一化后前四字命中比例（含接受与未接受的样本）
     * @param avgSimilarity 归一化编辑距离相似度均值，取值 [0,1]
     */
    @Builder
    public record VersionMetricsVO(int promptVersion,
                                   long total,
                                   long accepted,
                                   double acceptRate,
                                   long evaluated,
                                   long prefixHits,
                                   double prefixHitRate,
                                   double avgSimilarity) {
    }
}
