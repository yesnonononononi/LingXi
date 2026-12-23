package com.summit.lx.stats.domain.model;

/**
 * 一轮（{@code chat_turn}）的用量计数与任务用时。
 *
 * <p>把五个 token 计数与用时收敛成一个值对象：账本行的构造、对账投影、读侧聚合都要带它们，
 * 平铺成参数会让「多一个计数字段」变成一场到处改签名的运动。</p>
 *
 * <p>所有计数不得为负；{@code taskMillis} 任一时刻缺失时为 {@code null}（未知 ≠ 0）。</p>
 *
 * @param inputTokens     输入 token
 * @param outputTokens    输出 token
 * @param totalTokens     token 总量（含缓存与推理，由轮次侧上报的口径决定）
 * @param cacheTokens     缓存命中 token
 * @param reasoningTokens 推理 token
 * @param taskMillis      任务用时（毫秒）；未知为 {@code null}
 */
public record TokenUsageTotals(long inputTokens,
                               long outputTokens,
                               long totalTokens,
                               long cacheTokens,
                               long reasoningTokens,
                               Long taskMillis) {

    public TokenUsageTotals {
        inputTokens = requireNonNegative(inputTokens, "输入 token");
        outputTokens = requireNonNegative(outputTokens, "输出 token");
        totalTokens = requireNonNegative(totalTokens, "token 总量");
        cacheTokens = requireNonNegative(cacheTokens, "缓存 token");
        reasoningTokens = requireNonNegative(reasoningTokens, "推理 token");
        taskMillis = taskMillis == null || taskMillis < 0L ? null : taskMillis;
    }

    /** 一次都没用过的起点值（全 0、用时未知）。 */
    public static TokenUsageTotals empty() {
        return new TokenUsageTotals(0L, 0L, 0L, 0L, 0L, null);
    }

    private static long requireNonNegative(long value, String field) {
        if (value < 0L) {
            throw new IllegalArgumentException(field + "不能为负: " + value);
        }
        return value;
    }
}
