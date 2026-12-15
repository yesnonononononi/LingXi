package com.summit.dp.workflow.infrastructure.agentflow;

import com.summit.core.agent.Execution;
import com.summit.core.conversation.event.ExecutionCancelledEvent;
import com.summit.core.conversation.event.ExecutionCompleteEvent;
import com.summit.core.conversation.event.ExecutionErrorEvent;
import com.summit.core.conversation.event.ExecutionResumedEvent;
import com.summit.core.conversation.event.ExecutionSuspendedEvent;
import com.summit.core.runtime.RuntimeListener;
import com.summit.core.runtime.loop.ExecutionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;

/**
 * 节点执行续跑等待器：挂起的节点执行被批准后由框架在别的线程上接着跑，这里等到它进入终态。
 *
 * <p><b>为什么必须由事件唤醒而不是自己去跑</b>：审批通过后的恢复由 {@code SuspendedExecutionResumer}
 * 派发，恢复线程拿着执行跑完整段循环；调度方既不能阻塞它、也拿不到它的返回值，只能从框架事件
 * 知道这一次执行又动了。</p>
 *
 * <p><b>为什么要「先登记再读状态」</b>：状态提交与事件发布在两边，读状态和登记之间的空档里发生
 * 的终态不会留痕。先登记再读一次落库状态，任何在此之后的跃迁都会惊动已登记的等待者；
 * 在此之前的跃迁则会被这次读取看到。两种顺序组合起来才没有丢唤醒的窗口。</p>
 *
 * <p><b>它只听不判</b>：状态从哪来、能不能续跑是框架与恢复协调器的事，本类只回答「这条执行进终态了吗」。</p>
 */
@Component
@RequiredArgsConstructor
public class AgentFlowExecutionWatcher implements RuntimeListener {

    private final ExecutionRepository executionSnapshots;

    /** 一个执行同时只有一个调度方在等（一次运行里只有一个节点在跑）。 */
    private final Map<String, CountDownLatch> waiters = new ConcurrentHashMap<>();

    @Override
    public int order() {
        return 0;
    }

    @Override
    public void onExecutionResumed(ExecutionResumedEvent event) {
        wake(event.executionId());
    }

    @Override
    public void onExecutionSuspended(ExecutionSuspendedEvent event) {
        wake(event.executionId());
    }

    @Override
    public void onExecutionCompleted(ExecutionCompleteEvent event) {
        wake(event.executionId());
    }

    @Override
    public void onExecutionCancelled(ExecutionCancelledEvent event) {
        wake(event.executionId());
    }

    @Override
    public void onExecutionError(ExecutionErrorEvent event) {
        wake(event.executionId());
    }

    /**
     * 阻塞等到该执行进入终态，返回终态快照。
     *
     * <p>中间每一次挂起与恢复都会把等待者叫醒一次，叫醒后重读落库状态：还是挂起就接着等，
     * 进终态才返回 —— 一个节点里连续触发两次审批也是同一次等待里走完。</p>
     *
     * @param executionId 承载节点执行的执行标识
     * @return 该执行的终态快照
     */
    public Execution awaitTerminal(String executionId) {
        while (true) {
            CountDownLatch signal = new CountDownLatch(1);
            waiters.put(executionId, signal);
            try {
                Execution snapshot = executionSnapshots.findById(executionId).orElse(null);
                if (snapshot != null && snapshot.getExecutionState().isTerminal()) {
                    return snapshot;
                }
                await(signal);
            } finally {
                waiters.remove(executionId, signal);
            }
        }
    }

    private void await(CountDownLatch signal) {
        try {
            signal.await();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("等待节点执行续跑被中断", interrupted);
        }
    }

    private void wake(String executionId) {
        CountDownLatch signal = executionId == null ? null : waiters.get(executionId);
        if (signal != null) {
            signal.countDown();
        }
    }
}
