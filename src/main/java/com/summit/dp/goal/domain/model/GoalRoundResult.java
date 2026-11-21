package com.summit.dp.goal.domain.model;

/** 一次判定的落定结论，只有 CONTINUE 允许再跑一轮。 */
public enum GoalRoundResult {
    /** 验收通过 */
    ACHIEVED,
    /** 未通过但仍有进展余地 */
    CONTINUE,
    /** 同一失败原因连续出现，判定为原地打转 */
    STALLED,
    /** 轮次预算用尽 */
    EXHAUSTED;

    /** 是否需要再来一轮模型调用。 */
    public boolean requiresAnotherRound() {
        return this == CONTINUE;
    }

    /** 是否应当挂起等人工，而不是继续烧预算。 */
    public boolean requiresSuspend() {
        return this == STALLED || this == EXHAUSTED;
    }
}
