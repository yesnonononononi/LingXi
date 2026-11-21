package com.summit.dp.goal.application;

import com.summit.dp.goal.domain.model.GoalRoundResult;

/**
 * 一次判定的结论。
 *
 * <p>拦截器不做状态判断：它只把这里的结论翻译成「放行 / 续轮 / 挂起」，
 * 这样轮次预算与停滞规则只有一份实现，也就只有一份测试。</p>
 */
public record GoalVerdict(Outcome outcome, GoalVO goal, String gapText, String reason) {

    /** 判定结论。 */
    public enum Outcome {
        /** 会话没有活动目标：不拦普通对话 */
        NO_ACTIVE_GOAL,
        /** 验收通过，目标已达成 */
        ACHIEVED,
        /** 未通过但仍有余地，需要再来一轮 */
        CONTINUE,
        /** 同一失败原因连续出现，原地打转 */
        STALLED,
        /** 轮次预算用尽 */
        EXHAUSTED
    }

    public static GoalVerdict noActiveGoal() {
        return new GoalVerdict(Outcome.NO_ACTIVE_GOAL, null, null, "当前会话没有进行中的目标");
    }

    public static GoalVerdict achieved(GoalVO goal) {
        return new GoalVerdict(Outcome.ACHIEVED, goal, null, "验收通过，目标已达成");
    }

    public static GoalVerdict from(GoalRoundResult result, GoalVO goal, String gapText) {
        return switch (result) {
            case ACHIEVED -> achieved(goal);
            case CONTINUE -> new GoalVerdict(Outcome.CONTINUE, goal, gapText, "未达成，继续一轮");
            case STALLED -> new GoalVerdict(Outcome.STALLED, goal, gapText,
                    "同一失败原因连续出现，已挂起等待人工处理");
            case EXHAUSTED -> new GoalVerdict(Outcome.EXHAUSTED, goal, gapText,
                    "目标判定轮次已用尽，已挂起等待人工处理");
        };
    }

    /** 是否需要再来一轮模型调用。 */
    public boolean requiresAnotherRound() {
        return outcome == Outcome.CONTINUE;
    }

    /** 是否应当挂起，而不是继续烧预算。 */
    public boolean requiresSuspend() {
        return outcome == Outcome.STALLED || outcome == Outcome.EXHAUSTED;
    }
}
