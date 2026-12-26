package com.summit.lx.workflow.application.lifecycle.impl;

import com.summit.core.agent.Execution;
import com.summit.core.agent.ExecutionState;
import com.summit.core.runtime.loop.ExecutionControl;
import com.summit.core.runtime.loop.ExecutionRepository;
import com.summit.lx.execution.application.service.ExecutionLocator;
import com.summit.lx.execution.application.service.ResumeDisposition;
import com.summit.lx.session.domain.model.Session;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.workflow.application.lifecycle.*;
import com.summit.lx.workflow.infrastructure.lifecycle.ExecutionCoordination;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 生命周期编排实现：暂停、恢复两个动作的唯一落点。
 *
 * <p><b>启动失败收口不在这里</b>：那由 {@code StartupFailureCloser} 按角色提供，各启动点直接用。
 *
 * <p><b>手动恢复走「同步预检 + 异步派发」</b>：入口在请求线程里同步校验门禁并立即给出明确拒因，
 * 通过后交由 {@link ExecutionResumeCoordinator} 落库请求并由后台虚拟线程派发执行，不再占用
 * 请求线程跑整轮模型调用。清暂停标记（{@code USER_PAUSED} / {@code AUTO_ROUNDS}）与落库由
 * worker 在真正启动前完成，避免预检清完标记但入队失败时状态漂移。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExecutionLifecycleOrchestratorImpl implements ExecutionLifecycleOrchestrator {

    private final ExecutionRepository executionRepository;
    private final ExecutionControl executionControl;
    private final ExecutionLocator executionLocator;
    private final SuspensionGateChain gates;
    private final ExecutionResumeCoordinator resumeCoordinator;
    private final SessionRepository sessionRepository;

    /**
     * 暂停会话下仍在生命周期内的执行。
     *
     * <p>查询与发信号之间执行可能已结束，{@code IllegalStateException} 是正常竞争，
     * 不能报成服务器故障。会话标识由调用方校验，这里只认已解析好的正数。</p>
     *
     * <p><b>定时任务会话不支持交互式暂停</b>：它的执行由调度器独占推进，暂停后没有任何人工
     * 恢复动作，只会让任务永久卡在挂起态。用户要终止定时任务走「停止本次运行」。</p>
     */
    @Override
    public void pauseSessionExecution(String sessionId) {
        long parsedSessionId = Long.parseLong(sessionId);
        if (sessionRepository.findById(parsedSessionId).map(Session::isScheduled).orElse(false)) {
            throw new ClientException("定时任务会话不支持暂停，如需终止请直接停止");
        }
        for (String executionId : executionLocator.activeExecutionIds(parsedSessionId)) {
            try {
                executionControl.suspend(executionId);
            } catch (IllegalStateException error) {
                log.debug("暂停时执行已退出: executionId={}", executionId);
            }
        }
    }

    @Override
    public ResumeAcceptResult requestResume(ResumeRequest request) {
        if (request.triggerType() == ResumeTriggerType.MANUAL_USER_RESUME) {
            return acceptManualResume(request);
        }
        return queueResume(request);
    }

    /**
     * 手动恢复：锁内同步预检 → 入队异步派发。
     *
     * <p><b>预检只读不改</b>：不在这里清理 {@code USER_PAUSED}，清标记与写库由
     * {@link ExecutionResumeCoordinator} 的 worker 在复检通过后统一执行，保证单点落库。</p>
     *
     * <p><b>不能直接复用 {@link #queueResume}</b>：自动路径把 {@code ENDED} / {@code WAITING_OTHER_TOOLS}
     * 视作静默让位，而手动入口必须把它们翻译成明确的业务拒绝原因回给用户。</p>
     */
    private ResumeAcceptResult acceptManualResume(ResumeRequest request) {
        long executionId = numericId(request.executionId());
        synchronized (ExecutionCoordination.monitor(String.valueOf(executionId))) {
            Execution execution = executionRepository.findById(request.executionId()).orElse(null);
            if (execution == null) {
                return ResumeAcceptResult.blocked("该会话没有可恢复的执行");
            }
            GateCheckResult readiness = gates.checkReadiness(execution, request.triggerType());
            if (!readiness.allowed()) {
                return ResumeAcceptResult.blocked(readiness.reason());
            }
            if (execution.getExecutionState() != ExecutionState.SUSPENDED) {
                return ResumeAcceptResult.blocked("执行不可以恢复");
            }
        }
        ResumeDisposition disposition = resumeCoordinator.accept(executionId, request.triggerType());
        return switch (disposition) {
            case QUEUED -> ResumeAcceptResult.queued();
            case RUNNING -> ResumeAcceptResult.running();
            case WAITING_OTHER_TOOLS -> ResumeAcceptResult.blocked(UnresolvedToolSuspensionGate.BLOCKED_REASON);
            case ENDED -> ResumeAcceptResult.blocked("执行已结束，无法恢复");
            case FAILED -> ResumeAcceptResult.blocked("恢复派发失败");
        };
    }

    /**
     * 其余触发：先落恢复请求，再在事务提交后派发。
     *
     * <p>队列消费端会用同一套门禁在锁内复检一次 —— 这里的判定只是「要不要入队」，
     * 不是「能不能恢复」的最终结论。</p>
     */
    private ResumeAcceptResult queueResume(ResumeRequest request) {
        ResumeDisposition disposition = resumeCoordinator.accept(numericId(request.executionId()),
                request.triggerType());
        return switch (disposition) {
            case QUEUED -> ResumeAcceptResult.queued();
            case RUNNING -> ResumeAcceptResult.running();
            case ENDED -> ResumeAcceptResult.ended();
            case WAITING_OTHER_TOOLS -> ResumeAcceptResult.waitingUnresolved();
            case FAILED -> ResumeAcceptResult.blocked("恢复派发失败");
        };
    }

    private long numericId(String executionId) {
        try {
            return Long.parseLong(executionId);
        } catch (NumberFormatException error) {
            throw new IllegalStateException("执行 ID 必须是数字: executionId=" + executionId, error);
        }
    }
}
