package com.summit.dp.goal.application;

/**
 * 一次判定的输入。
 *
 * @param sessionId 目标所属会话
 * @param passed    验收命令是否通过；手工验收不产生本对象
 * @param gap       未通过时给模型看的失败摘要
 */
public record GoalVerdictCommand(long sessionId, boolean passed, String gap) {
}
