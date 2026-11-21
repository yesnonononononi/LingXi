package com.summit.dp.goal.domain.model;

/** 目标生命周期：只有 ACTIVE 参与上下文注入与自动判定。 */
public enum GoalStatus {
    /** 进行中 */
    ACTIVE,
    /** 已达成：判定器亲眼看到验收通过 */
    ACHIEVED,
    /** 卡住等人工：轮次用尽或连续无进展，不是失败 */
    BLOCKED,
    /** 用户撤销或被新目标覆盖 */
    ABANDONED
}
