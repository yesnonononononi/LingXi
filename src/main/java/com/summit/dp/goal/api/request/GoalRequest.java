package com.summit.dp.goal.api.request;

import com.summit.dp.goal.application.GoalCommand;

/**
 * 设定目标的请求体。
 *
 * @param sessionId     目标归属会话
 * @param goalText      目标正文
 * @param acceptCommand 验收命令；为空时不走命令型
 * @param acceptReview  未给验收命令时是否开启自动审查；两者都无则为人工验收
 */
public record GoalRequest(Long sessionId, String goalText, String acceptCommand, Boolean acceptReview) {

    public GoalCommand toCommand() {
        GoalCommand command = new GoalCommand();
        command.setSessionId(sessionId);
        command.setGoalText(goalText);
        command.setAcceptCommand(acceptCommand);
        command.setAcceptReview(acceptReview);
        return command;
    }
}
