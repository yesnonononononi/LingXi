package com.summit.dp.turn.application.port;

/**
 * 会话进行中目标的读端口。
 *
 * <p><b>为什么是端口而不是直接注入 GoalService</b>：轮次受理只需要「本轮有没有目标」这一个
 * 标量事实，不该把整个目标应用服务（含判定、撤销）拖进 turn 模块的依赖图。端口的方向也由
 * 此确定：turn 只声明需求，实现在 goal 模块内部，goal 不因此依赖 turn。</p>
 */
public interface ActiveGoalQuery {

    /**
     * 取会话当前进行中的目标 ID。
     *
     * @param sessionId 会话 ID
     * @return 目标 ID；没有进行中的目标时返回 {@code null}（不是 0，也不是抛异常）
     */
    Long findActiveGoalId(long sessionId);
}
