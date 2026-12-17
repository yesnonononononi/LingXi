package com.summit.dp.goal.application;

import com.summit.dp.goal.domain.model.GoalStatus;
import com.summit.dp.goal.domain.model.SessionGoal;

import java.time.Instant;

/** 目标快照：界面与上下文注入共用同一份口径。 */
public record GoalVO(Long goalId, Long sessionId, String goalText, String status,
                     int goalRounds, String lastGap, Instant updateAt) {

    public static GoalVO from(SessionGoal goal) {
        return new GoalVO(goal.getId(), goal.getSessionId(), goal.getGoalText(),
                goal.getStatus().name(), goal.getGoalRounds(), goal.getLastGap(), goal.getUpdateAt());
    }

    /** 只有进行中的目标参与注入与判定。 */
    public boolean isActive() {
        return GoalStatus.ACTIVE.name().equals(status);
    }
}
