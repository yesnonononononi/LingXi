package com.summit.dp.workflow.application.lifecycle;

import com.summit.dp.execution.application.service.ExecutionQueryService;
import com.summit.dp.execution.domain.model.ExecutionStatus;
import com.summit.dp.workflow.infrastructure.lifecycle.ExecutionCoordination;
import com.summit.dp.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 根会话受理准入的唯一判定点：只回答「执行侧是否空闲」，不掺队列策略。
 *
 * <p><b>为什么单独成类</b>：同一套判据原先散在受理入口、立即执行入口与待发送派发器三处，
 * 实现各不相同（有的只查内存、有的只查库、有的两样混拼），改一处必然漏一处。</p>
 *
 * <h2>为什么队列状态不在这里</h2>
 *
 * <p>「队列里还有消息算不算忙」取决于调用方在做什么：新消息受理要因此入队，
 * 而<b>派发器本身就是在消费队列</b> —— 把队列非空写进准入判定，派发器会永远判定自己忙而自锁。
 * 所以队列只有 {@code PendingTaskService#hasPending} 一份判据，由调用方按场景与这里的结果组合。</p>
 *
 * <h2>顺序即语义</h2>
 *
 * <p>内存判据在前（零 IO），库判据在后；同为库判据时「挂起」先于「未终结」——
 * 挂起能给出比「正在执行中」更准确的处理指引。顺序调整会改变用户看到的提示。</p>
 */
@Component
@RequiredArgsConstructor
public class RootAdmission {

    private final SessionExecutionRegistry sessionExecutionRegistry;
    private final ExecutionQueryService executionQueryService;

    /**
     * 判定该根会话此刻能否受理新一轮。
     *
     * @param rootSessionId 根会话标识
     * @return 放行或唯一阻断原因
     */
    public AdmissionResult check(long rootSessionId) {
        // 内存判定：运行资格与恢复窗口都在进程内，先查它们可以避免无意义的库查询。
        if (sessionExecutionRegistry.isRootRunning(rootSessionId)) {
            return AdmissionResult.blocked(AdmissionBlocker.RUNNING);
        }
        if (ExecutionCoordination.isResumingSession(rootSessionId)) {
            return AdmissionResult.blocked(AdmissionBlocker.RESUMING);
        }

        // 库判定：只看根会话自身的执行行，子执行归属子会话，天然不在范围内。
        List<ExecutionStatus> states = executionQueryService
                .latestStatesBySession(List.of(rootSessionId))
                .getOrDefault(rootSessionId, List.of());
        if (states.contains(ExecutionStatus.SUSPENDED)) {
            return AdmissionResult.blocked(AdmissionBlocker.SUSPENDED);
        }
        if (states.stream().anyMatch(state -> !state.isTerminal())) {
            return AdmissionResult.blocked(AdmissionBlocker.RUNNING);
        }
        return AdmissionResult.allow();
    }
}
