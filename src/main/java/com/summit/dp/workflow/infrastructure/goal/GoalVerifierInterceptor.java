package com.summit.dp.workflow.infrastructure.goal;

import com.summit.core.agent.Execution;
import com.summit.core.runtime.loop.InterceptorResult;
import com.summit.core.runtime.loop.LoopContext;
import com.summit.core.runtime.loop.LoopInterceptor;
import com.summit.core.runtime.loop.LoopResult;
import com.summit.dp.execution.ExecutionAttributes;
import com.summit.dp.goal.application.GoalService;
import com.summit.dp.goal.application.GoalVerdict;
import com.summit.dp.goal.application.GoalVerdictCommand;
import com.summit.dp.goal.application.GoalVO;
import com.summit.dp.workflow.infrastructure.goal.GoalAcceptanceRunner.Acceptance;
import com.summit.dp.workflow.infrastructure.harness.ExecutionIdentity;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * 自然收尾处的目标判定：模型想收工时，由可验证证据决定放行、续轮还是挂起。
 *
 * <p>选 -100（业务侧最晚）：等所有注料与上下文变更落定再判，避免拿一份还没补完的上下文下结论。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class GoalVerifierInterceptor implements LoopInterceptor {

    private final GoalService goals;
    private final GoalAcceptanceRunner acceptance;
    private final GoalGapDelivery delivery;

    @Override
    public int order() {
        return -100;
    }

    /**
     * 判定失败必须让整轮失败：吞掉异常等于静默放行一个没达成的目标，
     * 用户会以为工作做完了。
     */
    @Override
    public boolean catchErr() {
        return false;
    }

    @Override
    public InterceptorResult onBeforeComplete(LoopContext context) {
        Execution execution = context.getLoopMessages().getExecution();
        if (execution == null || (execution.getAgentRequest() != null
                && ExecutionAttributes.isUnattended(execution.getAgentRequest().runtimeParametersOrDefault().getAttributes()))) {
            return InterceptorResult.NONE;
        }
        Optional<GoalVO> active = goals.findActive(ExecutionIdentity.sessionId(execution));
        if (active.isEmpty()) {
            return InterceptorResult.NONE;
        }
        GoalVO goal = active.get();
        // 人工验收：只注入目标，不自动宣布达成，否则「模型说做完了」就等于完成。
        if (!goal.isCommandDriven()) {
            return InterceptorResult.NONE;
        }
        // 用户已请求停止：跑一条长命令只会白等一个已经没人要的结果。
        if (context.getSignal() != null && context.getSignal().isCancelRequired()) {
            return InterceptorResult.NONE;
        }

        Acceptance result = acceptance.run(execution, goal.acceptCommand());
        GoalVerdict verdict = goals.verify(new GoalVerdictCommand(goal.sessionId(), result.passed(), result.gap()));

        if (verdict.requiresSuspend()) {
            log.info("目标判定挂起: sessionId={}, outcome={}, rounds={}",
                    goal.sessionId(), verdict.outcome(), goal.goalRounds());
            return InterceptorResult.of(LoopResult.suspended(verdict.reason()), false);
        }
        if (!verdict.requiresAnotherRound()) {
            log.info("目标判定收口: sessionId={}, outcome={}", goal.sessionId(), verdict.outcome());
            return InterceptorResult.NONE;
        }
        delivery.append(context, verdict);
        log.info("目标未达成，继续一轮: sessionId={}, rounds={}", goal.sessionId(), goal.goalRounds() + 1);
        return InterceptorResult.of(LoopResult.continueLoop(), false);
    }
}
