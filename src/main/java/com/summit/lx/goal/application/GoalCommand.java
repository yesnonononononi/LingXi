package com.summit.lx.goal.application;

import lombok.Data;

/** 设定目标的入参：目标归属会话与目标正文。 */
@Data
public class GoalCommand {
    private Long sessionId;
    private String goalText;
}
