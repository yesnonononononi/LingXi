package com.summit.lx.stats.domain.model;

import java.util.List;

/**
 * 账本全量（或已过滤口径下）的累计读数。
 *
 * <p><b>为什么从账本聚合而不是读快照</b>：口径可以按「是否剔除定时任务与子代理」切换，
 * 快照存的是单一标量，切一次口径就得存两份并保证同步。账本一行一轮、维度都在行上，
 * 任意口径都是一次聚合，天然不会漂移。</p>
 *
 * <p>{@code turnCount} 是账本行数（每轮一行）—— 与旧快照「首次计入 +1」的口径一致：
 * 未采集到用量（{@code total_token_count} 为 NULL）的轮次从不入账，零用量的轮次照旧算一轮。</p>
 *
 * @param totalTokens       累计 token 总量（删会话不回退）
 * @param inputTokens       累计输入 token
 * @param outputTokens      累计输出 token
 * @param cacheTokens       累计缓存命中 token
 * @param reasoningTokens   累计推理 token
 * @param turnCount         累计计入的轮次数
 * @param longestTaskMillis 最长任务用时（毫秒）；无计时数据时为 0
 */
public record TokenUsageAggregate(long totalTokens,
                                  long inputTokens,
                                  long outputTokens,
                                  long cacheTokens,
                                  long reasoningTokens,
                                  long turnCount,
                                  long longestTaskMillis) {

    /** 没有任何账本行时的读数：确实一次都没用过。 */
    public static TokenUsageAggregate empty() {
        return new TokenUsageAggregate(0L, 0L, 0L, 0L, 0L, 0L, 0L);
    }

    /** 把所有账本行累加成累计读数（纯求和，与行序无关）。 */
    public static TokenUsageAggregate of(List<TokenUsageLedger> rows) {
        if (rows == null || rows.isEmpty()) {
            return empty();
        }
        long total = 0L;
        long input = 0L;
        long output = 0L;
        long cache = 0L;
        long reasoning = 0L;
        long longestTask = 0L;
        for (TokenUsageLedger row : rows) {
            TokenUsageTotals totals = row.totals();
            total += totals.totalTokens();
            input += totals.inputTokens();
            output += totals.outputTokens();
            cache += totals.cacheTokens();
            reasoning += totals.reasoningTokens();
            if (totals.taskMillis() != null) {
                longestTask = Math.max(longestTask, totals.taskMillis());
            }
        }
        return new TokenUsageAggregate(total, input, output, cache, reasoning, rows.size(), longestTask);
    }
}
