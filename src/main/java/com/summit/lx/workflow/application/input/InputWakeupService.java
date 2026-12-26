package com.summit.lx.workflow.application.input;

import com.summit.core.agent.Execution;
import com.summit.core.agent.ExecutionState;
import com.summit.core.runtime.loop.ExecutionRepository;
import com.summit.lx.execution.application.port.ExecutionActivity;
import com.summit.lx.workflow.application.lifecycle.GateCheckResult;
import com.summit.lx.workflow.application.lifecycle.ResumeAcceptancePort;
import com.summit.lx.workflow.application.lifecycle.ResumeTriggerType;
import com.summit.lx.workflow.application.lifecycle.SuspensionGateChain;
import com.summit.lx.workflow.infrastructure.lifecycle.ExecutionCoordination;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 提交和状态转换都只触发复查，检查失败不冒充空输入。 */
@Service
@RequiredArgsConstructor
@Slf4j
public class InputWakeupService {
    private final ObjectProvider<ExecutionRepository> executions;
    private final ObjectProvider<ExecutionActivity> activity;
    private final InputResolver inputs;
    private final InputAutomationPolicy policy;
    private final InputNoticeReporter notices;
    private final ObjectProvider<ResumeAcceptancePort> resumes;
    private final ObjectProvider<InputTurnContinuation> continuations;
    /** 自动唤醒必须过同一套挂起门禁：用户暂停与自动轮次上限都在那里拦。 */
    private final SuspensionGateChain gates;
    /** 外部 ACP 团队指挥者的独立唤醒入口（可选注入，兼容轻量单测直接构造 InputWakeupService）。 */
    @Autowired(required = false)
    private ObjectProvider<ExternalCommanderWakeupService> externalWakeups;
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();

    public CompletableFuture<Void> resumeIfInputPending(long executionId) {
        return CompletableFuture.runAsync(() -> {
            Execution completed = null;
            synchronized (ExecutionCoordination.monitor(String.valueOf(executionId))) {
                Execution execution = null;
                String batchKey = null;
                RuntimeException queryFailure = null;
                for (int attempt = 0; attempt < 2; attempt++) {
                    try {
                        execution = executions.getObject().findById(String.valueOf(executionId)).orElse(null);
                        if (execution == null) {
                            ExternalCommanderWakeupService external = externalWakeups == null
                                    ? null : externalWakeups.getIfAvailable();
                            if (external != null) {
                                external.wakeupByExecutionId(executionId);
                            }
                            return;
                        }
                        if (activity.getObject().isActive(String.valueOf(executionId))) return;
                        batchKey = inputs.pendingBatchKey(execution);
                        queryFailure = null;
                        break;
                    } catch (RuntimeException failure) {
                        queryFailure = failure;
                    }
                }
                if (queryFailure != null) {
                    notices.reportQueryFailure(executionId, "输入复查失败，未自动启动：" + queryFailure.getMessage());
                    log.error("输入复查失败: executionId={}", executionId, queryFailure);
                    return;
                }
                if (batchKey == null) return;
                String reason = policy.blockedReason(execution);
                if (reason != null) {
                    notices.report(execution, batchKey, reason);
                    return;
                }
                // 终态语义之后再过挂起门禁：用户暂停 / 自动轮次上限 / 未决卡片都拦住自动唤醒。
                GateCheckResult readiness = gates.checkReadiness(execution, ResumeTriggerType.AUTO_INPUT_WAKEUP);
                if (!readiness.allowed()) {
                    notices.report(execution, batchKey, readiness.reason());
                    return;
                }
                if (execution.getExecutionState() == ExecutionState.SUSPENDED) {
                    // 外部输入到位属于自动唤醒：门禁已在本方法上方查过，这里把来源一并交给消费端复检。
                    resumes.getObject().accept(executionId, ResumeTriggerType.AUTO_INPUT_WAKEUP);
                } else if (execution.getExecutionState() == ExecutionState.COMPLETED) {
                    completed = execution;
                }
            }
            // 新轮受理会创建另一执行，不能持旧执行门闩再取新执行门闩。
            if (completed != null) continuations.getObject().continueTurn(completed);
        }, workers).whenComplete((ignored, failure) -> {
            if (failure != null) log.error("输入自动处理失败: executionId={}", executionId, failure);
        });
    }

    @PreDestroy
    public void close() {
        workers.shutdownNow();
    }
}
