package com.summit.dp.stats.domain.model;

import java.time.Instant;
import java.util.List;

/**
 * 用户维度的 Token 累计快照（单行 JSON 的唯一形状）。
 *
 * <p><b>它只存「只能增量累加」的量</b>：总量、分子项、轮次数、最长任务用时。这些值没有
 * 任何一个能从窗口重算——账本的行会被删会话带走吗？不会，但窗口一变（例如将来加
 * 「近 30 天」）它们的口径就不同了；而它们是账单口径，本来就不该随窗口变化。</p>
 *
 * <p><b>日粒度读数不在这里</b>：峰值、连续天数、今日用量原先靠
 * {@code todayTokens} / {@code lastActiveDay} 这类标量状态机维护，跨天 resume 会低估峰值
 * （同一轮搬到次日时，差值被记在新的一天，状态机看得见「新的一天」却看不见「这轮原来在昨天」）。
 * 现在这些读数一律由 {@link TokenUsageCalendar} 从账本按天重算——账本是唯一真源，
 * 重算不会漂移，也就不需要「读侧再修正一次」这种补丁。</p>
 *
 * <p>所有计数都是 {@code long}：{@code int} 的上限 21 亿在重度使用下会被真实 token 数击穿。</p>
 *
 * @param totalTokens       历史累计 token 总量（账单口径，删会话不回退）
 * @param inputTokens       历史累计输入 token
 * @param outputTokens      历史累计输出 token
 * @param cacheTokens       历史累计缓存命中 token
 * @param reasoningTokens   历史累计推理 token
 * @param turnCount         累计计入的轮次数
 * @param longestTaskMillis 最长任务用时（毫秒）
 * @param refreshedAt       本快照的生成时刻
 */
public record TokenUsageSnapshot(long totalTokens,
                                 long inputTokens,
                                 long outputTokens,
                                 long cacheTokens,
                                 long reasoningTokens,
                                 long turnCount,
                                 long longestTaskMillis,
                                 Instant refreshedAt) {

    /** 空快照：库里还没有那一行时的起点，语义是「确实一次都没用过」。 */
    public static TokenUsageSnapshot empty(Instant now) {
        return new TokenUsageSnapshot(0L, 0L, 0L, 0L, 0L, 0L, 0L, now);
    }

    /**
     * 合并一批待结算增量，得到新快照。
     *
     * <p>纯求和，与顺序无关：这是「日粒度读数搬去账本重算」之后才成立的性质，
     * 也是当初那个状态机唯一真正需要顺序的地方。没有顺序依赖，就不需要排序、
     * 不需要 {@code today} 参数、也不会因为一批增量里混了不同日子而算错。</p>
     *
     * @param deltas 待结算增量
     * @param now    结算时刻，写进 {@code refreshedAt}
     * @return 合并后的新快照（不修改本对象）
     */
    public TokenUsageSnapshot merge(List<TokenUsageDelta> deltas, Instant now) {
        if (deltas == null || deltas.isEmpty()) {
            return this;
        }
        long total = this.totalTokens;
        long input = this.inputTokens;
        long output = this.outputTokens;
        long cache = this.cacheTokens;
        long reasoning = this.reasoningTokens;
        long turns = this.turnCount;
        long longestTask = this.longestTaskMillis;
        for (TokenUsageDelta delta : deltas) {
            total += delta.totalTokens();
            input += delta.inputTokens();
            output += delta.outputTokens();
            cache += delta.cacheTokens();
            reasoning += delta.reasoningTokens();
            turns += delta.turnCount();
            if (delta.taskMillis() != null) {
                longestTask = Math.max(longestTask, delta.taskMillis());
            }
        }
        return new TokenUsageSnapshot(total, input, output, cache, reasoning, turns, longestTask, now);
    }
}
