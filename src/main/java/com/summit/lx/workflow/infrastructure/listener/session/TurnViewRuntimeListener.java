package com.summit.lx.workflow.infrastructure.listener.session;

import com.summit.core.conversation.event.*;
import com.summit.core.runtime.RuntimeListener;
import com.summit.lx.workflow.application.projection.TurnViewBroadcaster;
import lombok.RequiredArgsConstructor;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;

/**
 * 轮次**状态边界**与**摘要压缩**上的块快照推送：开始 / 挂起 / 恢复 / 终态 / 摘要压缩各推一帧整轮快照。
 *
 * <p><b>为什么这些时点必须推整轮而不是增量</b>：状态边界往往伴随块的**结构性变化**
 * （新一轮模型调用产生新的思考/正文/工具块），增量列表表达不了「多了几块」。
 * 整轮快照由前端按 {@code viewVersion} 整体替换，天然幂等 —— 重复或乱序到达都无害。</p>
 *
 * <p><b>为什么不是每个用量事件都推</b>：见 {@link #onContextUpdated}。</p>
 *
 * <p><b>为什么 order 低于 {@code ChatTurnRuntimeListener}</b>：快照读的是
 * {@code chat_turn} 的<b>已落库状态</b>。轮次监听器负责把状态先写进去（它取
 * {@code HIGHEST_PRECEDENCE}），本类必须在它之后跑 —— 否则快照读到的是变更前的状态，
 * 前端会看到「终态事件带的是 RUNNING」。{@link Ordered#LOWEST_PRECEDENCE} 保证本类最后执行。</p>
 *
 * <p><b>异常隔离由框架负责</b>：{@code ContextEventPublisher} / {@code RuntimeEventPublisher} 按默认 {@code Behavior.CONTAIN}
 * 逐监听器隔离异常，旁路推送失败不会中断其他监听器或主执行流。</p>
 */
@Component
@RequiredArgsConstructor
public class TurnViewRuntimeListener implements RuntimeListener, ContextListener {

    private final TurnViewBroadcaster turnViewBroadcaster;

    @Override
    public int order() {
        return Ordered.LOWEST_PRECEDENCE;
    }

    @Override
    public void onExecutionStart(ExecutionStartEvent event) {
        snapshot(event);
    }

    @Override
    public void onExecutionSuspended(ExecutionSuspendedEvent event) {
        snapshot(event);
    }

    @Override
    public void onExecutionResumed(ExecutionResumedEvent event) {
        snapshot(event);
    }

    @Override
    public void onExecutionCompleted(ExecutionCompleteEvent event) {
        snapshot(event);
    }

    @Override
    public void onExecutionError(ExecutionErrorEvent event) {
        snapshot(event);
    }

    @Override
    public void onExecutionCancelled(ExecutionCancelledEvent event) {
        snapshot(event);
    }

    /**
     * 摘要压缩相位推整轮快照，其余用量事件不推。
     *
     * <p><b>为什么摘要压缩必须推</b>：压缩在轮次内部发生，不触发任何状态边界，但会话上的落库用量
     * 会被改写（{@code ContextCompactionService} 写回），前端需要立即看到用量回落与块结构校准，
     * 否则只能等到本轮终态才一次性对齐。</p>
     *
     * <p><b>为什么普通用量更新（{@code UPDATE}）不推</b>：那只是进度显示，前端已由 {@code CONTEXT_UPDATE}
     * 小帧刷新用量环；为它每轮再装配一帧整轮快照要读整轮消息、组装全部块，成本随轮数平方增长，
     * 而运行中会话的落库用量此刻并没有变（{@code TurnViewAssembler#resolveMetric} 取的是会话快照）。</p>
     *
     * <p><b>为什么跳过 PRUNE 档</b>：本地剪枝在每个检查点都会跑，既不落库用量，前端也不把它渲染成
     * 「压缩中」，推它只是白费一次整轮装配。</p>
     */
    @Override
    public void onContextUpdated(ContextUpdateEvent event) {
        if (!rewritesContext(event)) {
            return;
        }
        snapshot(event);
    }

    /** 只有摘要压缩真正改写了上下文与用量；普通用量更新与本地剪枝都只是观测。 */
    private static boolean rewritesContext(ContextUpdateEvent event) {
        return event != null
                && event.getPhase() != null
                && event.getPhase() != ContextUpdateEvent.Phase.UPDATE
                && event.getBand() != ContextUpdateEvent.Band.PRUNE;
    }

    /** 取执行 ID 推整轮快照；异常由 {@code RuntimeEventPublisher} 按 {@code Behavior.CONTAIN} 统一隔离。 */
    private void snapshot(Event event) {
        if (event == null || event.executionId() == null || event.executionId().isBlank()) {
            return;
        }
        turnViewBroadcaster.broadcastSnapshotForExecution(event.executionId());
    }
}
