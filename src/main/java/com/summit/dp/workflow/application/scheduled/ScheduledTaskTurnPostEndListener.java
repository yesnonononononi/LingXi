package com.summit.dp.workflow.application.scheduled;

import com.summit.core.agent.ExecutionState;
import com.summit.dp.workflow.application.turn.TurnPostEndContext;
import com.summit.dp.workflow.application.turn.TurnPostEndListener;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Instant;

/**
 * 定时任务轮次收尾监听器：在执行锁完全退出后统一结算成功、失败重试或取消。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ScheduledTaskTurnPostEndListener implements TurnPostEndListener {

    public static final int ORDER = -850;

    private final ScheduledTaskExecutionTracker tracker;
    private final ScheduledTaskSettlementService settlementService;

    @Override
    public int order() {
        return ORDER;
    }

    @Override
    public void onTurnEnded(TurnPostEndContext context) {
        if (context == null || context.sessionId() != context.rootSessionId()) {
            return;
        }
        Long taskId = tracker.taskIdOf(context.executionId());
        if (taskId == null) {
            return;
        }
        long executionId;
        try {
            executionId = Long.parseLong(context.executionId());
        } catch (NumberFormatException ignored) {
            tracker.unregister(context.executionId());
            return;
        }
        Instant now = Instant.now();
        if (context.completed()) {
            settlementService.settleSuccess(taskId, executionId, now);
            return;
        }
        if (context.terminalState() == ExecutionState.CANCELLED && context.failure() == null) {
            settlementService.settleCancelled(taskId, executionId, now);
            return;
        }
        settlementService.settleFailure(taskId, executionId, context.failure(), now);
    }
}
