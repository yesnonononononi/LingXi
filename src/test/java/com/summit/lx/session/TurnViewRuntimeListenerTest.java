package com.summit.lx.session;

import com.summit.core.compact.ContextUsageMetric;
import com.summit.core.conversation.event.ContextUpdateEvent;
import com.summit.core.conversation.event.ExecutionStartEvent;
import com.summit.core.conversation.event.ExecutionSuspendedEvent;
import com.summit.lx.workflow.application.projection.TurnViewBroadcaster;
import com.summit.lx.workflow.infrastructure.listener.agent.AgentEventListener;
import com.summit.lx.workflow.infrastructure.listener.session.TurnViewRuntimeListener;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * 快照监听器的**触发点覆盖**：状态边界与摘要压缩都要推，普通用量更新与本地剪枝推不得。
 *
 * <p><b>为什么单测这一条</b>：压缩不改变执行状态，期间不会触发任何状态边界事件。
 * 若 {@code onContextUpdate} 没接住摘要压缩，前端要等到本轮终态才看到用量回落 ——
 * 这是「功能静默缺失」，删掉一个 override 方法不会有任何编译错误。</p>
 *
 * <p><b>为什么反向也钉住</b>：普通用量更新每轮都来，接上它就是每轮一次整轮装配 ——
 * 读整轮消息、组装全部块，成本随轮数平方增长，而运行中会话的落库用量此刻并没有变。</p>
 */
class TurnViewRuntimeListenerTest {

    private static final String EXECUTION_ID = "9001";

    private final TurnViewBroadcaster broadcaster = mock(TurnViewBroadcaster.class);
    private final TurnViewRuntimeListener listener = new TurnViewRuntimeListener(broadcaster);

    @Test
    @DisplayName("摘要压缩完成推快照（压缩不触发状态边界，别让它成为盲区）")
    void summaryCompactionTriggersSnapshot() {
        listener.onContextUpdated(update(ContextUpdateEvent.Phase.SQUEEZE_COMPLETED,
                ContextUpdateEvent.Band.SUMMARY, 400));

        verify(broadcaster).broadcastSnapshotForExecution(EXECUTION_ID);
    }

    @Test
    @DisplayName("普通用量更新不推快照：每轮都来的进度事件由 CONTEXT_UPDATE 小帧刷新用量环")
    void plainUsageUpdateDoesNotTriggerSnapshot() {
        listener.onContextUpdated(update(ContextUpdateEvent.Phase.UPDATE, null, 1000));

        verify(broadcaster, never()).broadcastSnapshotForExecution(anyString());
    }

    @Test
    @DisplayName("PRUNE 本地剪枝不推快照：每个检查点都会跑，不落库也不渲染为压缩中")
    void pruneBandSqueezeDoesNotTriggerSnapshot() {
        listener.onContextUpdated(update(ContextUpdateEvent.Phase.SQUEEZE_STARTED,
                ContextUpdateEvent.Band.PRUNE, 1000));

        verify(broadcaster, never()).broadcastSnapshotForExecution(anyString());
    }

    @Test
    @DisplayName("状态边界照常推快照（对照组：用量之外的锚点不能丢）")
    void statusBoundariesStillTriggerSnapshot() {
        listener.onExecutionStart(new ExecutionStartEvent(EXECUTION_ID));
        verify(broadcaster).broadcastSnapshotForExecution(EXECUTION_ID);

        listener.onExecutionSuspended(new ExecutionSuspendedEvent(EXECUTION_ID));
        verify(broadcaster, times(2)).broadcastSnapshotForExecution(EXECUTION_ID);
    }

    @Test
    @DisplayName("执行 ID 缺失时静默跳过，绝不抛异常（同步广播链上抛错会跳过后续监听器）")
    void blankExecutionIdIsSkipped() {
        listener.onContextUpdated(new ContextUpdateEvent("", ContextUpdateEvent.Phase.SQUEEZE_COMPLETED,
                ContextUpdateEvent.Band.SUMMARY, new ContextUsageMetric(100, 8000, 0.0125), "压缩完成", Map.of()));

        verify(broadcaster, never()).broadcastSnapshotForExecution(anyString());
    }

    @Test
    @DisplayName("order 排在落库监听器之后且早于 AgentEventListener，保证终态快照先于 EXECUTION_COMPLETED")
    void snapshotRunsAfterPersistenceAndBeforeAgentEventBroadcast() {
        AgentEventListener agentEventListener = new AgentEventListener(null, null, null, null);
        assertTrue(listener.order() > 0, "必须排在默认 order=0 的落库监听器之后");
        assertTrue(listener.order() < agentEventListener.order(),
                "终态 TURN_SNAPSHOT 必须先于 AgentEventListener 的 EXECUTION_COMPLETED 推送");
    }

    private static ContextUpdateEvent update(ContextUpdateEvent.Phase phase, ContextUpdateEvent.Band band, int tokens) {
        return new ContextUpdateEvent(EXECUTION_ID, phase, band,
                new ContextUsageMetric(tokens, 8000, tokens / 8000.0), "用量变化", Map.of());
    }
}
