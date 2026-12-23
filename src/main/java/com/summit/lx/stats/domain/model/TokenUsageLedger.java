package com.summit.lx.stats.domain.model;

/**
 * 只增账本的一行：某一轮已经计入「历史累计」的用量与它的维度快照。
 *
 * <p><b>它为什么与会话解耦</b>：删会话会连带删掉 {@code chat_turn}（
 * {@code SessionDataPurger#purge}）。若累计只靠对 {@code chat_turn} 求和，用户每删一次会话
 * 历史总量就往下掉一格，而「一共用了多少 token」是账单口径，不该因为不看了就蒸发。
 * 账本不随会话删除，是历史累计的唯一真源。</p>
 *
 * <p><b>主键是轮次而不是执行</b>：resume 之后同一轮会被带着更大的最终用量再次收口，
 * 用轮次做键才能「覆盖写」—— 同一轮永远只占一行，不会重复计入。</p>
 */
public class TokenUsageLedger {

    private final Long turnId;
    private final Long sessionId;
    private final String statDay;
    private final TokenUsageTotals totals;
    private final TokenUsageDimensions dimensions;

    private TokenUsageLedger(Long turnId, Long sessionId, String statDay,
                             TokenUsageTotals totals, TokenUsageDimensions dimensions) {
        if (turnId == null) {
            throw new IllegalArgumentException("账本行必须有轮次标识");
        }
        if (totals == null) {
            throw new IllegalArgumentException("账本行必须有用量计数");
        }
        this.turnId = turnId;
        this.sessionId = sessionId;
        this.statDay = statDay;
        this.totals = totals;
        this.dimensions = dimensions == null ? TokenUsageDimensions.unknown() : dimensions;
    }

    /**
     * 造一行账本（值替换语义：传入的就是「已计入的全部」）。
     *
     * @param turnId     轮次标识（{@code chat_turn.id}）
     * @param sessionId  归属会话（仅供排查；会话删掉后指向一个不存在的 id）
     * @param statDay    收口本地日（{@code yyyy-MM-dd}）；时区重切时它是历史行的兜底
     * @param totals     用量计数与用时
     * @param dimensions 维度快照
     * @return 账本行
     */
    public static TokenUsageLedger of(Long turnId, Long sessionId, String statDay,
                                      TokenUsageTotals totals, TokenUsageDimensions dimensions) {
        return new TokenUsageLedger(turnId, sessionId, statDay, totals, dimensions);
    }

    /** 轮次标识（{@code chat_turn.id}），即本表主键。 */
    public Long turnId() {
        return turnId;
    }

    /** 归属会话，仅供排查。 */
    public Long sessionId() {
        return sessionId;
    }

    /** 收口本地日（{@code yyyy-MM-dd}）。 */
    public String statDay() {
        return statDay;
    }

    /** 该轮已计入的用量计数与用时。 */
    public TokenUsageTotals totals() {
        return totals;
    }

    /** 该轮的维度快照：终态时刻、模型、工作区、来源、子代理标记。 */
    public TokenUsageDimensions dimensions() {
        return dimensions;
    }
}
