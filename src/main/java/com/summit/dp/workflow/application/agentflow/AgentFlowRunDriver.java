package com.summit.dp.workflow.application.agentflow;

import com.summit.dp.shared.exception.ClientException;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 一条在跑运行的控制柄：调度线程与停止入口靠它传递「停止意图」「当前取消目标」与「裁判故障抉择」。
 *
 * <p><b>为什么不能只靠取消执行</b>：取消是发给某条节点执行的，而「下一步别再启动」是发给调度循环的。
 * 停止恰好落在两步之间时没有执行可取消，只有这份意图能挡住下一次进入节点。</p>
 *
 * <p><b>裁判故障抉择也在这里等</b>：它的等待方是调度线程本身，而唤醒方是用户点按钮 ——
 * 和停止一样是「另一条线程给调度线程递一句话」，所以归同一个控制柄管。等待期间点停止也走同一道唤醒：
 * 递进去一个空抉择，调度线程据此按停止意图收口。</p>
 *
 * <p><b>只在内存里</b>：进程重启后驱动线程本就不存在，遗留运行由启动清扫统一收口成 INTERRUPTED，
 * 不需要持久化这份意图。</p>
 */
final class AgentFlowRunDriver {

    private final long runId;
    private final AtomicBoolean stopRequested = new AtomicBoolean();
    /** 当前节点执行的执行标识：停止入口据此取消正在跑或挂起的那条执行。 */
    private volatile String nodeExecutionId;
    /** 等用户拍板的裁判故障抉择；没有待决事项时为 null。 */
    private CompletableFuture<AgentFlowJudgeDecision> pendingDecision;

    AgentFlowRunDriver(long runId) {
        this.runId = runId;
    }

    long runId() {
        return runId;
    }

    /**
     * 节点执行建立后登记取消目标。
     *
     * @return {@code true} 表示可以继续执行；{@code false} 表示登记前已收到停止意图，调用方应直接收口取消
     */
    synchronized boolean nodeExecution(String executionId) {
        this.nodeExecutionId = executionId;
        return !stopRequested.get();
    }

    /** 节点执行已进终态，取消目标作废。 */
    synchronized void clearNodeExecution() {
        this.nodeExecutionId = null;
    }

    boolean stopRequested() {
        return stopRequested.get();
    }

    /**
     * 开一个待决槽：先开槽再让界面亮出选项，用户手快也不会点空；若此前已请求停止则直接返回空抉择避免挂死。
     *
     * @return 这一步的等待句柄；用户拍板（或等的时候点停止）时被完成，停止时值为 {@code null}
     */
    synchronized CompletableFuture<AgentFlowJudgeDecision> expectDecision() {
        if (stopRequested.get()) {
            return CompletableFuture.completedFuture(null);
        }
        CompletableFuture<AgentFlowJudgeDecision> waiting = new CompletableFuture<>();
        pendingDecision = waiting;
        return waiting;
    }

    /**
     * 用户拍板。
     *
     * <p>没有待决事项（已经决策过、或运行刚被停止）时明确拒绝：界面上的按钮已经过期，
     * 静默吞掉会让用户以为自己的选择生效了。</p>
     */
    void decide(AgentFlowJudgeDecision decision) {
        CompletableFuture<AgentFlowJudgeDecision> waiting;
        synchronized (this) {
            waiting = pendingDecision;
            pendingDecision = null;
        }
        if (waiting == null || !waiting.complete(decision)) {
            throw new ClientException("该运行当前没有等待抉择的只读审查故障: " + runId);
        }
    }

    /**
     * 标记停止意图。
     *
     * @return 此刻的节点执行标识；尚未建立或已在收尾时为空
     */
    synchronized String requestStop() {
        stopRequested.set(true);
        CompletableFuture<AgentFlowJudgeDecision> waiting = pendingDecision;
        pendingDecision = null;
        if (waiting != null) {
            // 正在等用户拍板时点停止：空抉择唤醒调度线程，收口仍由调度线程自己落库。
            waiting.complete(null);
        }
        return nodeExecutionId;
    }
}
