package com.summit.dp.stats.infrastructure.persistence.po;

import lombok.Data;

/**
 * 对账投影的一行：轮次当前用量 + 账本已计入用量。
 *
 * <p>{@code settled*} 为 {@code null} 表示账本里还没有这一轮。这里不直接用实体 PO：
 * 它带着 {@code LEFT JOIN} 的两侧列，既不是 {@code chat_turn} 的行，也不是账本的行，
 * 硬套任何一个都会让 {@code toPO()} 变成谎言。</p>
 */
@Data
public class TurnUsageReconcilePO {

    private Long turnId;
    private Long sessionId;
    private String statDay;
    private Long totalTokens;
    private Long inputTokens;
    private Long outputTokens;
    private Long cacheTokens;
    private Long reasoningTokens;
    private Long taskMillis;

    private Long settledTotalTokens;
    private Long settledInputTokens;
    private Long settledOutputTokens;
    private Long settledCacheTokens;
    private Long settledReasoningTokens;
}
