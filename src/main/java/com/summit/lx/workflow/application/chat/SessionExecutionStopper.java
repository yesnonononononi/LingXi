package com.summit.lx.workflow.application.chat;

import com.summit.core.runtime.loop.ExecutionControl;
import com.summit.lx.agent.domain.model.Agent;
import com.summit.lx.agent.domain.repository.AgentRepository;
import com.summit.lx.execution.domain.model.Execution;
import com.summit.lx.execution.domain.repository.ExecutionRepository;
import com.summit.lx.session.domain.model.Session;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.workflow.application.pending.PendingTaskService;
import com.summit.lx.workflow.application.runtime.RootAgentExecutionRouter;
import com.summit.lx.workflow.application.runtime.RootAgentExecutionStrategy;
import com.summit.lx.workflow.application.runtime.SubAgentDelegationRouter;
import com.summit.lx.workflow.infrastructure.lifecycle.ExecutionCoordination;
import com.summit.lx.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** 停止先关闭登记；一次批量查询补齐重启后尚未加载的执行。 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SessionExecutionStopper {
    private final SessionRepository sessions;
    private final ExecutionRepository executions;
    private final SessionExecutionRegistry registry;
    private final ExecutionControl control;
    private final PendingTaskService pendingTasks;

    @Autowired(required = false)
    private RootAgentExecutionRouter rootExecutionRouter;
    @Autowired(required = false)
    private SubAgentDelegationRouter subAgentDelegationRouter;
    @Autowired(required = false)
    private AgentRepository agentRepository;

    public void stop(long rootSessionId) {
        Set<String> executionIds;
        synchronized (ExecutionCoordination.monitor("control:" + rootSessionId)) {
            pendingTasks.pauseForStop(rootSessionId);
            executionIds = collectRunning(rootSessionId);
        }
        cancelStrategyRootsQuietly(rootSessionId);
        cancelAll(rootSessionId, executionIds);
    }

    /**
     * 取消当前运行，但<b>不</b>暂停待发送队列：立即发送用的就是这条链路。
     *
     * <p>与 {@link #stop(long)} 的唯一差别是少了 {@code pauseForStop}。这个差别正好构成
     * 两者的语义分界：用户手停把队头暂停，接力时无队头可派发，队列自然停摆；立即发送保留
     * 可派发的队头，于是轮次收尾的接力（{@code PendingTurnPostEndListener}）会把这一条发出去。</p>
     *
     * <p>登记与取消仍在同一把 {@code control:} 锁内取值、锁外取消，与停止一样避开
     * 「运行线程按执行锁提交检查点」的死等。</p>
     */
    public void interrupt(long rootSessionId) {
        Set<String> executionIds;
        synchronized (ExecutionCoordination.monitor("control:" + rootSessionId)) {
            executionIds = collectRunning(rootSessionId);
        }
        cancelStrategyRootsQuietly(rootSessionId);
        cancelAll(rootSessionId, executionIds);
    }

    private void cancelStrategyRootsQuietly(long rootSessionId) {
        if (rootExecutionRouter == null) {
            return;
        }
        for (RootAgentExecutionStrategy strategy : rootExecutionRouter.allStrategies()) {
            try {
                strategy.cancelRoot(rootSessionId);
            } catch (RuntimeException e) {
                log.debug("取消策略根会话失败: rootSessionId={}, strategy={}, error={}",
                        rootSessionId, strategy.getClass().getSimpleName(), e.toString());
            }
        }
    }

    /** 锁内收集「本会话树上所有可能还在跑的执行」：进程内登记 + 库里的未终结行。 */
    private Set<String> collectRunning(long rootSessionId) {
        Set<String> executionIds = new LinkedHashSet<>(registry.cancelRoot(rootSessionId));
        Set<Long> sessionIds = new LinkedHashSet<>();
        sessionIds.add(rootSessionId);
        sessions.findSessionTree(rootSessionId).stream().map(Session::getId).forEach(sessionIds::add);
        for (Execution execution : executions.findUnfinishedBySessions(sessionIds)) {
            String executionId = String.valueOf(execution.getId());
            registry.restoreExecution(rootSessionId, execution.getSessionId(), executionId);
            executionIds.add(executionId);
        }
        return executionIds;
    }

    /**
     * 终止单个子会话的执行：与 {@link #stop(long)} 同一条取消链路，范围收到一个子会话。
     *
     * <p>不调 {@code pauseForStop}：待发送队列是「用户停止根会话」的语义，子代理没有用户队列。
     * 登记先标（含「已受理但尚未建行」的待启动窗口，否则它会在取消之后照常开跑），
     * 落库取消在锁外逐个进行 —— 运行线程按执行锁提交检查点，不能持根登记锁等它收尾。</p>
     *
     * @param rootSessionId  根会话标识：子执行登记挂在根视图下，取消必须回到根上找槽位
     * @param childSessionId 被终止的子会话标识
     * @return 本次发出的取消条数；{@code 0} 表示该子会话当前没有未结束的执行
     */
    public int stopChild(long rootSessionId, long childSessionId) {
        Set<String> executionIds;
        synchronized (ExecutionCoordination.monitor("control:" + rootSessionId)) {
            executionIds = new LinkedHashSet<>(registry.cancelChildren(rootSessionId, childSessionId));
            for (Execution execution : executions.findUnfinishedBySessions(List.of(childSessionId))) {
                String executionId = String.valueOf(execution.getId());
                registry.restoreExecution(rootSessionId, execution.getSessionId(), executionId);
                executionIds.add(executionId);
            }
        }
        boolean strategyCancelled = cancelStrategyChildQuietly(rootSessionId, childSessionId);
        int cancelled = cancelAll(rootSessionId, executionIds);
        return (cancelled == 0 && strategyCancelled && !executionIds.isEmpty()) ? executionIds.size() : cancelled;
    }

    private boolean cancelStrategyChildQuietly(long rootSessionId, long childSessionId) {
        if (subAgentDelegationRouter == null || agentRepository == null) {
            return false;
        }
        Session child = sessions.findById(childSessionId).orElse(null);
        if (child == null || child.getAgentId() == null) {
            return false;
        }
        Agent agent = agentRepository.findById(child.getAgentId()).orElse(null);
        if (agent == null) {
            return false;
        }
        return subAgentDelegationRouter.find(agent.effectiveKind())
                .map(strategy -> {
                    try {
                        return strategy.cancelChild(rootSessionId, childSessionId, agent);
                    } catch (RuntimeException e) {
                        log.debug("取消策略子会话失败: rootSessionId={}, childSessionId={}, kind={}, error={}",
                                rootSessionId, childSessionId, agent.effectiveKind(), e.toString());
                        return false;
                    }
                })
                .orElse(false);
    }

    /** 锁外逐个取消：批量读取之后可能已终结，跳过是正常情况，但落库失败不能吞掉。 */
    private int cancelAll(long rootSessionId, Collection<String> executionIds) {
        int cancelled = 0;
        IllegalStateException persistenceFailure = null;
        for (String executionId : executionIds) {
            try {
                control.cancel(executionId);
                cancelled++;
            } catch (IllegalStateException failure) {
                // 已终结的执行、未建行的排队任务都在这里让位；槽位取消标记已经挡住后续开跑。
                log.warn("停止执行跳过或失败: rootSessionId={}, executionId={}, error={}",
                        rootSessionId, executionId, failure.getMessage());
                if (isPersistenceFailure(failure) && persistenceFailure == null) {
                    persistenceFailure = failure;
                }
            }
        }
        if (persistenceFailure != null) {
            throw persistenceFailure;
        }
        return cancelled;
    }

    private static boolean isPersistenceFailure(IllegalStateException failure) {
        return failure.getCause() != null
                || (failure.getMessage() != null && failure.getMessage().contains("保存执行检查点失败"));
    }
}
