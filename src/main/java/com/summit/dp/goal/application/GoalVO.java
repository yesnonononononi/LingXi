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

    /** 命令型才自动判定；手工型由人自己宣布达成。 */
    public boolean isCommandDriven() {
        return GoalAcceptKind.COMMAND.name().equals(acceptKind);
    }
}
