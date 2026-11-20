package com.summit.dp.stats.domain.model;

import java.time.Instant;

/**
 * 只增账本的一行：某一轮已经计入「历史累计」的用量。
 *
 * <p><b>它为什么与会话解耦</b>：删会话会连带删掉 {@code chat_turn}（
 * {@code SessionDataPurger#purge}）。若累计只靠对 {@code chat_turn} 求和，用户每删一次会话
 * 历史总量就往下掉一格，而「一共用了多少 token」是账单口径，不该因为不看了就蒸发。
 * 账本不随会话删除，是历史累计的唯一真源。</p>
 *
 * <p><b>主键是轮次而不是执行</b>：resume 之后同一轮会被带着更大的最终用量再次收口，
 * 用轮次做键才能「覆盖写 + 取差值」—— 同一轮永远只占一行，不会重复计入。</p>
 */
public class TokenUsageLedger {

    /** 轮次标识（{@code chat_turn.id}），即本表主键。 */
    private final Long turnId;
    /** 归属会话，仅供排查；会话删掉后这里会指向一个不存在的 id。 */
    private final Long sessionId;
    /** 收口本地日（{@code yyyy-MM-dd}）。 */
    private final String statDay;
    /** 该轮已计入的输入 token。 */
    private long inputTokens;
    /** 该轮已计入的输出 token。 */
    private long outputTokens;
    /** 该轮已计入的 token 总量。 */
    private long totalTokens;
    /** 该轮已计入的缓存命中 token。 */
    private long cacheTokens;
    /** 该轮已计入的推理 token。 */
    private long reasoningTokens;
    /** 该轮任务用时（毫秒）；未知为 {@code null}。 */
    private Long taskMillis;
    /** 落库时间列，由仓储按库内默认值处理，这里只做读写不参与业务判断。 */
    private Instant createTime;
    private Instant updateTime;

    private TokenUsageLedger(Long turnId, Long sessionId, String statDay, long inputTokens,
                             long outputTokens, long totalTokens, long cacheTokens, long reasoningTokens,
                             Long taskMillis, Instant createTime, Instant updateTime) {
        if (turnId == null) {
            throw new IllegalArgumentException("账本行必须有轮次标识");
        }
        this.turnId = turnId;
        this.sessionId = sessionId;
        this.statDay = statDay;
        this.inputTokens = requireNonNegative(inputTokens, "输入 token");
        this.outputTokens = requireNonNegative(outputTokens, "输出 token");
        this.totalTokens = requireNonNegative(totalTokens, "token 总量");
        this.cacheTokens = requireNonNegative(cacheTokens, "缓存 token");
        this.reasoningTokens = requireNonNegative(reasoningTokens, "推理 token");
        this.taskMillis = taskMillis == null || taskMillis < 0L ? null : taskMillis;
        this.createTime = createTime;
        this.updateTime = updateTime;
    }

    /**
     * 造一行新账本（值替换语义：传入的就是「已计入的全部」）。
     *
     * @param turnId          轮次标识
     * @param sessionId       归属会话
     * @param statDay         收口本地日
     * @param inputTokens     输入 token
     * @param outputTokens    输出 token
     * @param totalTokens     token 总量
     * @param cacheTokens     缓存 token
     * @param reasoningTokens 推理 token
     * @param taskMillis      任务用时（毫秒）
     * @return 账本行
     */
    public static TokenUsageLedger of(Long turnId, Long sessionId, String statDay,
                                      long inputTokens, long outputTokens, long totalTokens,
                                      long cacheTokens, long reasoningTokens, Long taskMillis) {
        return new TokenUsageLedger(turnId, sessionId, statDay, inputTokens, outputTokens,
                totalTokens, cacheTokens, reasoningTokens, taskMillis, null, null);
    }

    /** 从库里的行还原（时间列只回读，不参与业务）。 */
    public static TokenUsageLedger restore(Long turnId, Long sessionId, String statDay,
                                           long inputTokens, long outputTokens, long totalTokens,
                                           long cacheTokens, long reasoningTokens, Long taskMillis,
                                           Instant createTime, Instant updateTime) {
        return new TokenUsageLedger(turnId, sessionId, statDay, inputTokens, outputTokens,
                totalTokens, cacheTokens, reasoningTokens, taskMillis, createTime, updateTime);
    }

    public Long getTurnId() {
        return turnId;
    }

    public Long getSessionId() {
        return sessionId;
    }

    public String getStatDay() {
        return statDay;
    }

    public long getInputTokens() {
        return inputTokens;
    }

    public long getOutputTokens() {
        return outputTokens;
    }

    public long getTotalTokens() {
        return totalTokens;
    }

    public long getCacheTokens() {
        return cacheTokens;
    }

    public long getReasoningTokens() {
        return reasoningTokens;
    }

    public Long getTaskMillis() {
        return taskMillis;
    }

    public Instant getCreateTime() {
        return createTime;
    }

    public Instant getUpdateTime() {
        return updateTime;
    }

    private static long requireNonNegative(long value, String field) {
        if (value < 0L) {
            throw new IllegalArgumentException(field + "不能为负: " + value);
        }
        return value;
    }
}
