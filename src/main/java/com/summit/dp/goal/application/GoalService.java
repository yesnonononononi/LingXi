package com.summit.dp.goal.application;

import java.util.Optional;

/**
 * 目标应用服务：目标的唯一写入入口，也是判定规则的唯一实现点。
 *
 * <p>业务失败一律抛 {@code ClientException}（中文文案直接回给调用方），
 * 不返回半成品快照。事务边界在这里。</p>
 */
public interface GoalService {

    /** 设定或重设会话目标；重设即覆盖同一行并按新目标清零轮次。 */
    GoalVO setGoal(GoalCommand command);

    /** 读取进行中的目标，供上下文注入与判定使用。 */
    Optional<GoalVO> findActive(long sessionId);

    /** 读取会话目标本体（含已结束状态），供界面回看。 */
    Optional<GoalVO> findCurrent(long sessionId);

    /** 用户撤销目标；重复撤销不改变任何事实。 */
    void abandon(long sessionId);

    /** 记录一次判定结论并给出「放行 / 续轮 / 挂起」的决定。 */
    GoalVerdict verify(GoalVerdictCommand command);
}
