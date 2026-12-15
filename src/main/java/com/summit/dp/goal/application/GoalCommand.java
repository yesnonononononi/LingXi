package com.summit.dp.goal.application;

import lombok.Data;

/** 设定目标的入参：有验收命令是命令型，显式开启审查是审查型，两者都没有那么手工验收。 */
@Data
public class GoalCommand {
    private Long sessionId;
    private String goalText;
    private String acceptCommand;
    /** 未给验收命令时，是否由只读审查裁判自动判定 */
    private Boolean acceptReview;
}
