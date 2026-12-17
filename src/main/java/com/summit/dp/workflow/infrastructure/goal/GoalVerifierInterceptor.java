package com.summit.dp.workflow.infrastructure.goal;

import com.summit.core.agent.Execution;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.core.runtime.loop.InterceptorResult;
import com.summit.core.runtime.loop.LoopContext;
import com.summit.core.runtime.loop.LoopInterceptor;
import com.summit.core.runtime.loop.LoopResult;
import com.summit.dp.execution.ExecutionAttributes;
import com.summit.dp.goal.application.GoalService;
import com.summit.dp.goal.application.GoalVO;
import com.summit.dp.goal.application.GoalVerdict;
import com.summit.dp.goal.application.GoalVerdictCommand;
import com.summit.dp.shared.vo.block.ToolSurface;
import com.summit.dp.workflow.infrastructure.agentflow.ReadOnlyReviewJudge;
import com.summit.dp.workflow.infrastructure.agentflow.ReviewEvidenceCollector;
import com.summit.dp.workflow.infrastructure.agentflow.ReviewRequest;
import com.summit.dp.workflow.infrastructure.agentflow.ReviewVerdict;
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
 *
 * <p><b>两档自动验收共用同一条状态机</b>：命令型看退出码，审查型看只读裁判的结论，
 * 谁判完都交给 {@code goals.verify} 走同一份轮次预算与停滞规则 —— 判定差异只在「凭什么说通过了」。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class GoalVerifierInterceptor implements LoopInterceptor {

    private final GoalService goals;
    private final GoalAcceptanceRunner acceptance;
    private final GoalGapDelivery delivery;
    private final ReadOnlyReviewJudge judge;
    private final ReviewEvidenceCollector evidence;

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
        if (!goal.autoVerified()) {
            return InterceptorResult.NONE;
        }
        // 用户已请求停止：跑一条长命令只会白等一个已经没人要的结果。
        if (context.getSignal() != null && context.getSignal().isCancelRequired()) {
            return InterceptorResult.NONE;
        }

        Evidence evidenceResult = goal.isReviewDriven()
                ? review(execution, goal) : command(execution, goal);
        if (evidenceResult.suspendReason() != null) {
            log.info("目标判定挂起等人工: sessionId={}, reason={}",
                    goal.sessionId(), evidenceResult.suspendReason());
            return InterceptorResult.of(LoopResult.suspended(evidenceResult.suspendReason()), false);
        }

        GoalVerdict verdict = goals.verify(
                new GoalVerdictCommand(goal.sessionId(), evidenceResult.passed(), evidenceResult.gap()));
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

    /** 命令型：按验收命令的退出码判定。 */
    private Evidence command(Execution execution, GoalVO goal) {
        Acceptance result = acceptance.run(execution, goal.acceptCommand());
        return new Evidence(result.passed(), result.gap(), null);
    }

    /**
     * 审查型：由只读裁判依据目标与客观工具事实判定。
     *
     * <p><b>只有旁路模型才判</b>：{@code fallbackModelId} 传空，没配旁路模型时裁判直接报故障挂起等人工，
     * 不会拿主对话的高价模型在用户背后反复自评。</p>
     *
     * <p><b>裁判故障挂起，不消耗轮次</b>：判定没做成不是目标没达成，记一轮只会把预算烧在故障上。</p>
     */
    private Evidence review(Execution execution, GoalVO goal) {
        ReviewVerdict verdict = judge.judge(new ReviewRequest(goal.goalText(), null, null,
                lastReply(execution), evidence.collect(execution.getId()), null));
        if (verdict.judgeFault()) {
            return new Evidence(false, null, "只读审查未能判定，目标判定已暂停等人工处理：" + verdict.reason());
        }
        return new Evidence(verdict.passed(), verdict.reason(), null);
    }

    /** 最后一轮答复正文；停在工具轮次时没有交付正文，按空处理。 */
    private static String lastReply(Execution execution) {
        AiMessageEntity reply = execution.getAiMessage();
        if (reply == null) {
            return null;
        }
        boolean endedOnToolCall = !ToolSurface.renderable(reply.getToolCalls()).isEmpty();
        return endedOnToolCall ? null : reply.text();
    }

    /**
     * 一次判定拿到的事实。
     *
     * @param passed        是否达成
     * @param gap           未达成时给下一轮的差距；达成时为空
     * @param suspendReason 非空表示这次判定没做成，直接挂起等人工，不再写轮次
     */
    private record Evidence(boolean passed, String gap, String suspendReason) {
    }
}
