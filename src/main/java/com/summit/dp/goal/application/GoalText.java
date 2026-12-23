package com.summit.dp.goal.application;

import com.summit.dp.goal.domain.model.GoalRules;

/**
 * 目标文案渲染。
 *
 * <p>{@link #render(GoalVO)} 必须对同一份目标稳定输出：注入器按文本相等判断
 * 「模型还看得到这条」，正文里夹带轮次、时间之类的动态字段会让它每轮都重新追加一条。</p>
 */
public final class GoalText {

    private GoalText() {
    }

    /** 目标本体：两条通道（每轮注入、压缩附件）共用同一段文本。 */
    public static String render(GoalVO goal) {
        if (goal == null) {
            return "";
        }
        StringBuilder text = new StringBuilder();
        text.append("[Current Goal] This task must be driven through to passing acceptance; do not declare completion prematurely:\n")
                .append(goal.goalText()).append('\n')
                .append("Verification method: a read-only review judge decides whether the goal is met based on actual tool evidence from this turn; ")
                .append("self-reports are not evidence. Get it genuinely done before wrapping up.\n");
        if (goal.lastGap() != null && !goal.lastGap().isBlank()) {
            text.append("Reason the previous review did not pass (resolve this first; do not repeat the previous approach):\n")
                    .append(goal.lastGap()).append('\n');
        }
        return text.toString();
    }

    /** 判定失败后的续轮提示：只讲缺口与纪律，不重复目标正文。 */
    public static String renderGap(GoalVerdict verdict) {
        GoalVO goal = verdict.goal();
        String gap = verdict.gapText() == null || verdict.gapText().isBlank()
                ? "The previous round did not pass review" : verdict.gapText();
        return "The goal is not yet met; do not wrap up this turn.\n"
                + "Failure reason: " + GoalRules.cap(gap, GoalRules.MAX_GAP) + "\n"
                + (goal == null ? "" : "Reviewed rounds: " + goal.goalRounds() + "/" + GoalRules.MAX_ROUNDS + "\n")
                + "Fix this specific issue directly; repeating the same failure consecutively will be treated as spinning and suspended.\n"
                + "Do not repeat completed steps, and do not report unverified work as completed.";
    }
}
