package com.summit.dp.stats.domain.model;

/**
 * 一轮（turn）相对账本的用量增量。
 *
 * <p><b>为什么是「增量」而不是「一行的值」</b>：账本按 {@code turnId} 覆盖写，同一轮在
 * resume 之后可能被框架带着更大的最终用量再次收口。结算时取「当前值 − 账本里已计入的值」，
 * 既补上新增部分，也不会把同一轮算两遍。</p>
 *
 * <p>所有字段都不得为负：负增量只可能来自「用量被改小」，那是数据异常而非业务事实，
 * 由调用方按 0 处理（见 {@code TurnUsageReconcile#toDelta()}）。</p>
 *
 * @param turnId          轮次标识（{@code chat_turn.id}）
 * @param day             该轮收口时的本地日（{@code yyyy-MM-dd}）；未知时为 {@code null}
 * @param totalTokens     本轮新增的 token 总量
 * @param inputTokens     本轮新增的输入 token
 * @param outputTokens    本轮新增的输出 token
 * @param cacheTokens     本轮新增的缓存命中 token
 * @param reasoningTokens 本轮新增的推理 token
 * @param turnCount       本轮是否首次计入（1 = 新账本行，0 = 已有行只补差值）
 * @param taskMillis      本轮任务用时（毫秒）；未知时为 {@code null}
 */
public record TokenUsageDelta(long turnId,
                              String day,
                              long totalTokens,
                              long inputTokens,
                              long outputTokens,
                              long cacheTokens,
                              long reasoningTokens,
                              long turnCount,
                              Long taskMillis) {

    /** 这一轮什么都没新增（账本已是最新），不必下游再处理。 */
    public boolean isNoop() {
        return totalTokens == 0L && inputTokens == 0L && outputTokens == 0L
                && cacheTokens == 0L && reasoningTokens == 0L && turnCount == 0L;
    }
}
