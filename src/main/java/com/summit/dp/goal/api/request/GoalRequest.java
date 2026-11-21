package com.summit.dp.goal.api.request;

import com.summit.dp.goal.application.GoalCommand;

/**
 * 设定目标的请求体。
 *
 * @param sessionId     目标归属会话
 * @param goalText      目标正文
 * @param acceptCommand 验收命令；为空表示人工验收
 */
public record GoalRequest(Long sessionId, String goalText, String acceptCommand) {

    public GoalCommand toCommand() {
        GoalCommand command = new GoalCommand();
        command.setSessionId(sessionId);
        command.setGoalText(goalText);
        command.setAcceptCommand(acceptCommand);
        return command;
    }
}
