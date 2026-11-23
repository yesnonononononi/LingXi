package com.summit.dp.turn.domain.model;

/**
 * 一个会话内「自身轮次」的时序与用量累计（读时现算，不落库）。
 *
 * <p><b>为什么只认自身轮次</b>：统计口径是「这个会话自己花了多少」。子 Agent 委派在自己的
 * 会话里独立成轮，按 {@code session_id} 过滤天然把它们排除在外 —— 否则同一份开销会在父子
 * 两个会话里各算一遍。</p>
 *
 * <p><b>为什么存的是分子分母而不是算好的比率</b>：会话统计跨多轮，比率必须由
 * Σ分子/Σ分母 得到；先算每轮比率再平均是错的（短轮次被赋予和长轮次相同的权重）。
 * 派生值在这里统一算，前端不再重算，避免两边口径漂移。</p>
 *
 * <p>各字段的 {@code null} 语义是「没有可用的样本」，与 0 严格区分：一次非流式调用的
 * {@code ttftMillis} 为 null，只能被跳过，不能被当成 0 参与平均。</p>
 */
public record ChatTurnTimingStats(
        /** 参与计时的轮次数。 */
        int timedTurnCount,
        /** 模型墙钟累计（毫秒，跨 loop round）。 */
        long modelMillis,
        /** 有首 token 采样的轮次数。 */
        int ttftSampleCount,
        /** 首 token 延迟累计（毫秒）。 */
        long ttftMillisSum,
        /** 纯生成时长累计（毫秒，每轮 output − 该轮 TTFT）。 */
        long generationMillis,
        /** 参与 TPS 计算的输出 token 累计。 */
        long outputTokens,
        /** 输入 token 累计。 */
        long inputTokens,
        /** 缓存命中 token 累计（属于输入明细）。 */
        long cacheTokens) {

    /** 空累计：查不到任何已计时轮次时的返回值，所有派生值为 null。 */
    public static ChatTurnTimingStats empty() {
        return new ChatTurnTimingStats(0, 0L, 0, 0L, 0L, 0L, 0L, 0L);
    }

    /** 没有任何已计时轮次：下发时整块时序为 null，而不是一堆 0。 */
    public boolean isEmpty() {
        return timedTurnCount <= 0;
    }

    /** 平均首 token 延迟；无样本时 null（不当作 0）。 */
    public Integer avgFirstTokenMillis() {
        return ttftSampleCount <= 0 ? null : (int) Math.round((double) ttftMillisSum / ttftSampleCount);
    }

    /**
     * 加权输出速度（tokens/秒）= Σ输出 token / Σ生成时长。
     *
     * <p>分母为 0（样本缺失或时长不可测）时返回 null：0 TPS 会被读成「模型卡死」。</p>
     */
    public Double tokensPerSecond() {
        if (generationMillis <= 0) {
            return null;
        }
        return outputTokens * 1000d / generationMillis;
    }

    /** 缓存命中率 = Σ缓存 / Σ输入；无输入样本时 null。 */
    public Double cacheHitRatio() {
        return inputTokens <= 0 ? null : (double) cacheTokens / inputTokens;
    }
}
