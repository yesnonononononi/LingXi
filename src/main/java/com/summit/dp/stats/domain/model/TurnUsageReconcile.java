package com.summit.dp.stats.domain.model;

/**
 * 一条「轮次当前用量 vs 账本已计入用量」的对账行。
 *
 * <p><b>为什么要对账而不是「事件来了就加」</b>：终态事件会重放（收口脚本被
 * {@code ExecutionStartupReaper} 按 {@code closure_pending=1} 重做），也会在同一轮上
 * 二次到达（resume 之后再完成，框架带的是该执行的最终累计值）。凭事件累加必然重复计数。
 * 这里改为「拿库里的当前值跟账本比」，重复触发时差值为 0，与触发次数无关 —— 也就是
 * <b>幂等靠状态比对，不靠「谁来过一次」</b>。</p>
 *
 * <p>{@code settled*} 为 {@code null} 表示账本里还没有这一轮，也就是首次计入。</p>
 *
 * @param turnId                轮次标识
 * @param sessionId             归属会话（仅供排查）
 * @param day                   收口本地日（{@code yyyy-MM-dd}）
 * @param totalTokens           库里的当前累计值
 * @param inputTokens           库里的当前输入值
 * @param outputTokens          库里的当前输出值
 * @param cacheTokens           库里的当前缓存值
 * @param reasoningTokens       库里的当前推理值
 * @param taskMillis            该轮任务用时（毫秒）
 * @param settledTotalTokens    账本里已计入的总量
 * @param settledInputTokens    账本里已计入的输入
 * @param settledOutputTokens   账本里已计入的输出
 * @param settledCacheTokens    账本里已计入的缓存
 * @param settledReasoningTokens 账本里已计入的推理
 */
public record TurnUsageReconcile(long turnId,
                                 Long sessionId,
                                 String day,
                                 long totalTokens,
                                 long inputTokens,
                                 long outputTokens,
                                 long cacheTokens,
                                 long reasoningTokens,
                                 Long taskMillis,
                                 Long settledTotalTokens,
                                 Long settledInputTokens,
                                 Long settledOutputTokens,
                                 Long settledCacheTokens,
                                 Long settledReasoningTokens) {

    /**
     * 转成待并入快照的增量。
     *
     * <p><b>负差值一律截到 0</b>：出现「库里比账本小」只可能是用量被改小（数据异常）或账本
     * 被手工修改。历史累计是账单口径，不因为一次异常读数就回退。</p>
     *
     * @return 增量；若这一轮没有任何变化则 {@code turnCount} 为 0、其余为 0
     */
    public TokenUsageDelta toDelta() {
        boolean firstTime = settledTotalTokens == null;
        return new TokenUsageDelta(turnId, day,
                Math.max(0L, totalTokens - orZero(settledTotalTokens)),
                Math.max(0L, inputTokens - orZero(settledInputTokens)),
                Math.max(0L, outputTokens - orZero(settledOutputTokens)),
                Math.max(0L, cacheTokens - orZero(settledCacheTokens)),
                Math.max(0L, reasoningTokens - orZero(settledReasoningTokens)),
                firstTime ? 1L : 0L,
                taskMillis);
    }

    /** 结算后写回账本的那一行（值替换语义，不做累加）。 */
    public TokenUsageLedger toLedger() {
        return TokenUsageLedger.of(turnId, sessionId, day, inputTokens, outputTokens,
                totalTokens, cacheTokens, reasoningTokens, taskMillis);
    }

    private static long orZero(Long value) {
        return value == null ? 0L : value;
    }
}
