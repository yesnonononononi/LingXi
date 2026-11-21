package com.summit.dp.goal.infrastructure.query;

import com.summit.dp.goal.application.GoalService;
import com.summit.dp.goal.application.GoalVO;
import com.summit.dp.turn.application.port.ActiveGoalQuery;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 会话活动目标端口的实现（goal 侧）。
 *
 * <p>接受轮次时用它把「本轮在哪个目标下执行」写进轮次快照。查不到目标不算错误 ——
 * 绝大多数轮次本来就没有目标。</p>
 */
@Component
@RequiredArgsConstructor
public class ActiveGoalQueryAdapter implements ActiveGoalQuery {

    private final GoalService goalService;

    @Override
    public Long findActiveGoalId(long sessionId) {
        return goalService.findActive(sessionId).map(GoalVO::goalId).orElse(null);
    }
}
