package com.summit.dp.goal.domain.model;

/**
 * 验收方式：命令型与审查型由系统判定，手工型只注入目标、由人自己宣布达成。
 */
public enum GoalAcceptKind {
    /** 按固定命令的退出码判定，不经过模型自述 */
    COMMAND,
    /** 没有验收命令时，由只读审查裁判依据客观工具事实判定是否达成 */
    REVIEW,
    /** 不自动判定，避免把「模型说做完了」当成完成 */
    MANUAL
}
