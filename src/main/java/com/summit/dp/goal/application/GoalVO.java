package com.summit.dp.goal.application;

import com.summit.dp.goal.domain.model.GoalAcceptKind;
import com.summit.dp.goal.domain.model.GoalStatus;
import com.summit.dp.goal.domain.model.SessionGoal;

import java.time.Instant;

/** 目标快照：界面与上下文注入共用同一份口径。 */
public record GoalVO(Long goalId, Long sessionId, String goalText, String acceptKind,
                     String acceptCommand, String status, int goalRounds, String lastGap,
                     Instant updateAt) {

    public static GoalVO from(SessionGoal goal) {
        return new GoalVO(goal.getId(), goal.getSessionId(), goal.getGoalText(),
                goal.getAcceptKind().name(), goal.getAcceptCommand(), goal.getStatus().name(),
                goal.getGoalRounds(), goal.getLastGap(), goal.getUpdateAt());
    }

    /** 只有进行中的目标参与注入与判定。 */
    public boolean isActive() {
        return GoalStatus.ACTIVE.name().equals(status);
    }

    /** 命令型才按退出码判定。 */
    public boolean isCommandDriven() {
        return GoalAcceptKind.COMMAND.name().equals(acceptKind);
    }

    /** 审查型由只读审查裁判判定。 */
    public boolean isReviewDriven() {
        return GoalAcceptKind.REVIEW.name().equals(acceptKind);
    }

    /** 由系统自动判定的两档（命令型与审查型）；手工型不自动宣布达成。 */
    public boolean autoVerified() {
        return isCommandDriven() || isReviewDriven();
    }
}
