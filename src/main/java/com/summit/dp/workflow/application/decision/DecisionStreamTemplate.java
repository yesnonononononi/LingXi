package com.summit.dp.workflow.application.decision;

import com.summit.dp.execution.application.service.ExecutionLocator;
import com.summit.dp.workflow.application.port.SessionEventStream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.function.Function;

/**
 * 请求级 SSE 决策的唯一时序：<b>先建流 → 再提交决策 → 恢复落定才关流</b>。
 *
 * <p>顺序不可调：恢复请求在决策事务提交后立刻派发，提交时还没连接，恢复期事件就丢在空气里；
 * 反过来的错误更常见 —— 提交完就关流，前端会以为恢复已经结束。关流时机只能由落定回调给出
 * （成功、被取代、门禁暂缓、启动失败、中断、派发被拒都会落定），因此宁可晚关也不能早关。</p>
 */
@Component
@RequiredArgsConstructor
public class DecisionStreamTemplate {

    private final ExecutionLocator executionLocator;
    private final SessionEventStream stream;

    /**
     * @param conversationId 卡片所属会话，流按它的根会话寻址
     * @param decide         提交决策的回调：入参是本次请求的落定回调，需挂到决议命令上
     * @return 请求级 SSE 流
     */
    public SseEmitter submit(long conversationId, Function<Runnable, DecisionReceipt> decide) {
        SseEmitter emitter = stream.connect(executionLocator.resolveRootSessionId(conversationId));
        DecisionReceipt receipt;
        try {
            receipt = decide.apply(() -> stream.finish(emitter));
        } catch (RuntimeException failure) {
            // 决策没落库：这条流不会有任何后续事件，必须当场以错误收尾再原样抛出。
            emitter.completeWithError(failure);
            throw failure;
        }
        if (!receipt.decisionApplied()) {
            // 幂等 no-op：没有登记恢复，也就不会有落定回调，这里直接关流。
            stream.finish(emitter);
        }
        return emitter;
    }
}
