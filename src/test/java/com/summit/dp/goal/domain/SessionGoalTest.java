package com.summit.dp.goal.domain;

import com.summit.dp.goal.application.GoalVO;
import com.summit.dp.goal.application.GoalText;
import com.summit.dp.goal.domain.model.GoalAcceptKind;
import com.summit.dp.goal.domain.model.GoalRoundResult;
import com.summit.dp.goal.domain.model.GoalRules;
import com.summit.dp.goal.domain.model.GoalStatus;
import com.summit.dp.goal.domain.model.SessionGoal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 目标状态机与文案渲染（纯领域，无数据库）。
 *
 * <p>覆盖停滞检测看指纹而不看原文、轮次用尽挂起、达成清掉失败痕迹，
 * 以及「同一份目标的注入文本必须稳定」这条注入幂等的前提。</p>
 */
class SessionGoalTest {

    private static final long SESSION_ID = 9001L;
    private static final long GOAL_ID = 100L;

    @Test
    @DisplayName("同一失败原因连续出现即挂起，换一种说法但数字不同仍算同一个原因")
    void repeatedIdenticalFailureBlocksTheGoal() {
        SessionGoal goal = goal();

        assertEquals(GoalRoundResult.CONTINUE, goal.recordFailure("编译失败：找不到符号 A，行 12"));
        assertEquals(GoalRoundResult.CONTINUE, goal.recordFailure("编译失败：找不到符号 A，行 37"));
        assertEquals(GoalRoundResult.STALLED, goal.recordFailure("编译失败：找不到符号 A，行 58"));

        assertEquals(GoalStatus.BLOCKED, goal.getStatus());
        assertEquals(3, goal.getGoalRounds());
    }

    @Test
    @DisplayName("不同失败原因打断停滞计数，不会误判为原地打转")
    void differentFailuresResetTheStallCounter() {
        SessionGoal goal = goal();

        assertEquals(GoalRoundResult.CONTINUE, goal.recordFailure("编译失败：找不到符号 A"));
        assertEquals(GoalRoundResult.CONTINUE, goal.recordFailure("测试失败：3 个用例未通过"));
        assertEquals(GoalRoundResult.CONTINUE, goal.recordFailure("编译失败：找不到符号 A"));

        assertEquals(GoalStatus.ACTIVE, goal.getStatus());
    }

    @Test
    @DisplayName("轮次预算用尽后挂起，不再继续烧 token")
    void exhaustedRoundsBlockTheGoal() {
        SessionGoal goal = goal();

        GoalRoundResult result = GoalRoundResult.CONTINUE;
        for (int round = 0; round < GoalRules.MAX_ROUNDS; round++) {
            // 每轮换一个字母后缀：指纹会把数字抹成 #，用数字区分等于自己制造「同一原因」。
            result = goal.recordFailure("失败类型 " + (char) ('a' + round));
        }

        assertEquals(GoalRoundResult.EXHAUSTED, result);
        assertEquals(GoalStatus.BLOCKED, goal.getStatus());
        assertEquals(GoalRules.MAX_ROUNDS, goal.getGoalRounds());
    }

    @Test
    @DisplayName("达成后清掉失败痕迹，压缩附件不再携带过期原因")
    void achievedGoalDropsTheFailureTrace() {
        SessionGoal goal = goal();
        goal.recordFailure("编译失败：找不到符号 A");

        assertEquals(GoalRoundResult.ACHIEVED, goal.recordAchieved());

        assertEquals(GoalStatus.ACHIEVED, goal.getStatus());
        assertNull(goal.getLastGap());
        assertEquals(0, goal.getStallCount());
        assertFalse(goal.isActive());
    }

    @Test
    @DisplayName("同一份目标渲染出的注入文本必须逐字相同，否则每轮都会重复追加一条")
    void renderedGoalTextIsStable() {
        SessionGoal goal = goal();
        GoalVO first = GoalVO.from(goal);
        GoalVO second = GoalVO.from(goal);

        assertEquals(GoalText.render(first), GoalText.render(second));
        assertTrue(GoalText.render(first).contains("由系统执行命令"), "命令型目标必须写明验收方式");
    }

    @Test
    @DisplayName("命令型目标的验收命令参与渲染，手工型不显示命令")
    void manualGoalRendersWithoutCommand() {
        SessionGoal manual = SessionGoal.create(200L, SESSION_ID, "把文档补完",
                GoalAcceptKind.MANUAL, null, Instant.now());

        String text = GoalText.render(GoalVO.from(manual));

        assertTrue(text.contains("人工验收"));
        assertFalse(text.contains("验收命令"));
    }

    private SessionGoal goal() {
        return SessionGoal.create(GOAL_ID, SESSION_ID, "把测试补到全绿",
                GoalAcceptKind.COMMAND, "mvn -o test", Instant.now());
    }
}
