package com.summit.dp.goal.application;

import lombok.Data;

/** 设定目标的入参；{@code acceptCommand} 为空表示手工验收。 */
@Data
public class GoalCommand {
    private Long sessionId;
    private String goalText;
    private String acceptCommand;
}
