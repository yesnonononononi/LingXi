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
        text.append("【当前目标】本次任务必须推进到验收通过，不要自行宣布完成：\n")
                .append(goal.goalText()).append('\n');
        if (goal.isCommandDriven()) {
            text.append("验收方式：由系统执行命令 `").append(goal.acceptCommand())
                    .append("`，退出码 0 才算达成。先让它真正通过，再谈收尾。\n");
        } else if (goal.isReviewDriven()) {
            text.append("验收方式：由只读审查裁判依据本轮的真实工具事实判定是否达成，")
                    .append("自述不算证据。先让它真正做成，再谈收尾。\n");
        } else {
            text.append("验收方式：人工验收，由用户自己确认达成。\n");
        }
        if (goal.lastGap() != null && !goal.lastGap().isBlank()) {
            text.append("上次判定未通过的原因（先解决它，不要重复上一轮的做法）：\n")
                    .append(goal.lastGap()).append('\n');
        }
        return text.toString();
    }

    /** 判定失败后的续轮提示：只讲缺口与纪律，不重复目标正文。 */
    public static String renderGap(GoalVerdict verdict) {
        GoalVO goal = verdict.goal();
        String gap = verdict.gapText() == null || verdict.gapText().isBlank()
                ? "上一轮判定未通过" : verdict.gapText();
        return "目标尚未达成，本轮不能收尾。\n"
                + "失败原因：" + GoalRules.cap(gap, GoalRules.MAX_GAP) + "\n"
                + (goal == null ? "" : "已判定轮次：" + goal.goalRounds() + "/" + roundsOf(goal) + "\n")
                + "请针对这条原因动手修复；同一个原因连续出现会被判定为原地打转并挂起。\n"
                + "不要重复已完成的步骤，也不要把没通过的工作说成已完成。";
    }

    private static int roundsOf(GoalVO goal) {
        return goal.isReviewDriven() ? GoalRules.MAX_REVIEW_ROUNDS : GoalRules.MAX_ROUNDS;
    }
}
