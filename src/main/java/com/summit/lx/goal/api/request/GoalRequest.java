package com.summit.lx.goal.api.request;

import com.summit.lx.goal.application.GoalCommand;

/**
 * 设定目标的请求体。
 *
 * @param sessionId 目标归属会话
 * @param goalText  目标正文
 */
public record GoalRequest(Long sessionId, String goalText) {

    public GoalCommand toCommand() {
        GoalCommand command = new GoalCommand();
        command.setSessionId(sessionId);
        command.setGoalText(goalText);
        return command;
    }
}
