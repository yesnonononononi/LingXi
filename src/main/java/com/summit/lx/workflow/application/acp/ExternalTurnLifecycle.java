package com.summit.lx.workflow.application.acp;

import com.summit.core.agent.ExecutionState;
import com.summit.core.conversation.event.ExecutionCancelledEvent;
import com.summit.core.conversation.event.ExecutionCompleteEvent;
import com.summit.core.conversation.event.ExecutionErrorEvent;
import com.summit.core.conversation.event.ExecutionResumedEvent;
import com.summit.core.conversation.event.ExecutionSuspendedEvent;
import com.summit.lx.acp.application.port.AcpClient;
import com.summit.lx.execution.ExecutionStatusCodes;
import com.summit.lx.execution.application.service.ExecutionCheckpointService;
import com.summit.lx.shared.event.BlockEventType;
import com.summit.lx.turn.application.service.ChatTurnService;
import com.summit.lx.turn.domain.model.ChatTurnStatus;
import com.summit.lx.workflow.application.projection.TurnViewBroadcaster;
import com.summit.lx.workflow.infrastructure.listener.agent.AgentEventListener;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.delegation.ExternalTurnRecorder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

/**
 * 外部 ACP 轮次生命周期共享组件：
 * 根会话直连（{@code ExternalRootExecutor}）与异步子委派（{@code ExternalAsyncDelegationSubmitter}）
 * 共用同一套审批挂起/恢复状态机、在飞段静默收口、快照广播与终态落账逻辑，避免双份状态机漂移。
 */
@Slf4j
@Component
public class ExternalTurnLifecycle {

    private final ExecutionCheckpointService executionCheckpointService;
    private final ChatTurnService chatTurnService;
    private final TurnViewBroadcaster turnViewBroadcaster;
    private final AgentEventListener agentEventListener;

    public ExternalTurnLifecycle(ExecutionCheckpointService executionCheckpointService,
                                 ChatTurnService chatTurnService,
                                 TurnViewBroadcaster turnViewBroadcaster,
                                 AgentEventListener agentEventListener) {
        this.executionCheckpointService = executionCheckpointService;
        this.chatTurnService = chatTurnService;
        this.turnViewBroadcaster = turnViewBroadcaster;
        this.agentEventListener = agentEventListener;
    }

    /** 单轮外部执行的共享状态句柄（每个轮次独立实例，随轮次结束废弃）。 */
    public static final class TurnHandle {
        private final long rootSessionId;
        private final long sessionId;
        private final long executionId;
        private final String executionIdStr;
        private volatile Long turnId;
        private volatile Map<String, Object> eventMeta;
        /** 是否停在审批等待中：只有挂起态才能被恢复回运行态。 */
        private final AtomicBoolean suspended = new AtomicBoolean(false);
        private final Object stateLock = new Object();
        private final AtomicBoolean settled = new AtomicBoolean(false);

        /** 句柄存活于整轮：轮次号与事件元数据在落库后才确定，由执行入口补挂，故不进构造器。 */
        public TurnHandle(long rootSessionId, long sessionId, long executionId, String executionIdStr) {
            this.rootSessionId = rootSessionId;
            this.sessionId = sessionId;
            this.executionId = executionId;
            this.executionIdStr = executionIdStr;
        }

        /** 挂上本轮轮次号（轮次行落库后调用）。 */
        public void attachTurnId(Long turnId) {
            this.turnId = turnId;
        }

        /** 挂上本轮事件元数据（未挂时终态事件只落库、不广播）。 */
        public void attachEventMeta(Map<String, Object> eventMeta) {
            this.eventMeta = eventMeta;
        }

        /** 进入审批等待：执行挂起，等待审批卡片。 */
        public void markSuspended() {
            this.suspended.set(true);
        }

        /** 退出审批等待，回到运行态。 */
        public void markRunning() {
            this.suspended.set(false);
        }

        /** 当前是否停在审批等待中。 */
        public boolean suspended() { return suspended.get(); }

        public long rootSessionId() { return rootSessionId; }
        public long sessionId() { return sessionId; }
        public long executionId() { return executionId; }
        public String executionIdStr() { return executionIdStr; }
        public Long turnId() { return turnId; }
        public Map<String, Object> eventMeta() { return eventMeta; }
    }

    /**
     * 构造外部 ACP 流式监听器：统一处理文本/思考/工具流式分片与审批等待/恢复状态机。
     *
     * @param handle      本轮状态句柄
     * @param recorder    本轮产物记录器
     * @param activeCheck 占用活性判定（根执行检查未取消，子执行检查槽位仍归属当前子执行）
     */
    public AcpClient.SessionUpdateListener createStreamListener(TurnHandle handle,
                                                                ExternalTurnRecorder recorder,
                                                                BooleanSupplier activeCheck) {
        return new AcpClient.SessionUpdateListener() {
            @Override
            public void onTextChunk(String text) {
                recorder.recordText(text);
            }

            @Override
            public void onThoughtChunk(String thought) {
                recorder.recordThought(thought);
            }

            @Override
            public void onToolCall(AcpClient.ToolCallUpdate update) {
                recorder.start(update);
            }

            @Override
            public void onToolCallCompleted(AcpClient.ToolCallUpdate update) {
                recorder.complete(update);
            }

            @Override
            public void onApprovalWaiting() {
                boolean transitioned = false;
                synchronized (handle.stateLock) {
                    if (handle.settled.get() || !activeCheck.getAsBoolean()) {
                        return;
                    }
                    try {
                        executionCheckpointService.save(ExecutionCheckpointService.CheckpointWrite.withoutBody(
                                handle.executionId, handle.sessionId, ExecutionStatusCodes.SUSPENDED,
                                null, null, null));
                        handle.markSuspended();
                        chatTurnService.markWaiting(handle.executionIdStr, handle.rootSessionId);
                        transitioned = true;
                    } catch (RuntimeException e) {
                        log.warn("外部 ACP 执行切入等待审批状态失败: executionId={}, error={}",
                                handle.executionIdStr, e.toString());
                    }
                }
                if (transitioned) {
                    broadcastQuietly(handle.turnId);
                    if (handle.eventMeta != null) {
                        try {
                            agentEventListener.onExecutionSuspended(
                                    new ExecutionSuspendedEvent(handle.executionIdStr, handle.eventMeta));
                        } catch (RuntimeException e) {
                            log.debug("广播外部 ACP 执行挂起事件失败: executionId={}, error={}",
                                    handle.executionIdStr, e.toString());
                        }
                    }
                }
            }

            @Override
            public void onApprovalResumed() {
                boolean resumed = false;
                synchronized (handle.stateLock) {
                    if (handle.settled.get() || !activeCheck.getAsBoolean()) {
                        return;
                    }
                    if (handle.suspended()) {
                        try {
                            executionCheckpointService.save(ExecutionCheckpointService.CheckpointWrite.withoutBody(
                                    handle.executionId, handle.sessionId, ExecutionStatusCodes.RUNNING,
                                    null, null, null));
                            handle.markRunning();
                            chatTurnService.markRunning(handle.executionIdStr, Instant.now(), handle.rootSessionId);
                            resumed = true;
                        } catch (RuntimeException e) {
                            log.warn("外部 ACP 执行从等待审批恢复运行态失败: executionId={}, error={}",
                                    handle.executionIdStr, e.toString());
                        }
                    }
                }
                if (resumed) {
                    broadcastQuietly(handle.turnId);
                    if (handle.eventMeta != null) {
                        try {
                            agentEventListener.onExecutionResumed(
                                    new ExecutionResumedEvent(handle.executionIdStr, handle.eventMeta));
                        } catch (RuntimeException e) {
                            log.debug("广播外部 ACP 执行恢复事件失败: executionId={}, error={}",
                                    handle.executionIdStr, e.toString());
                        }
                    }
                }
            }
        };
    }

    /** 原远端会话无法经原生端点恢复、被迫新建会话时的轮次提示。 */
    public static final String REBUILT_SESSION_NOTICE = "外部代理未能恢复原有会话，已开启新会话。";

    /** 在轮次上记录「远端会话未能恢复」提示（由应用层统一落库，不越权侵入底层客户端）。 */
    public void recordRebuiltNotice(TurnHandle handle) {
        if (handle == null) {
            return;
        }
        try {
            chatTurnService.recordNotice(handle.executionIdStr, REBUILT_SESSION_NOTICE, handle.rootSessionId);
        } catch (RuntimeException e) {
            log.warn("记录外部 ACP 会话重建提示失败: executionId={}, error={}", handle.executionIdStr, e.toString());
        }
    }

    /** 统一终态落账：收口轮次行、执行检查点、广播快照与终态事件。 */
    public void settleTerminal(TurnHandle handle, ExecutionState terminalState, String errorMessage) {
        ChatTurnStatus turnStatus = switch (terminalState) {
            case COMPLETED -> ChatTurnStatus.COMPLETED;
            case CANCELLED -> ChatTurnStatus.CANCELLED;
            default -> ChatTurnStatus.FAILED;
        };
        int statusCode = switch (terminalState) {
            case COMPLETED -> ExecutionStatusCodes.COMPLETED;
            case CANCELLED -> ExecutionStatusCodes.CANCELLED;
            default -> ExecutionStatusCodes.FAILED;
        };

        synchronized (handle.stateLock) {
            handle.settled.set(true);
            try {
                if (terminalState == ExecutionState.FAILED && errorMessage != null) {
                    chatTurnService.recordFailureReason(handle.executionIdStr, errorMessage, handle.rootSessionId);
                }
                chatTurnService.markTerminal(handle.executionIdStr, turnStatus,
                        null, null, null, Instant.now(), handle.rootSessionId);
            } catch (RuntimeException e) {
                log.warn("收口外部轮次失败: executionId={}, status={}, error={}",
                        handle.executionIdStr, turnStatus, e.toString());
            }

            try {
                executionCheckpointService.save(ExecutionCheckpointService.CheckpointWrite.withoutBody(
                        handle.executionId, handle.sessionId, statusCode, null, null, Instant.now()));
                executionCheckpointService.clearClosurePending(handle.executionId);
            } catch (RuntimeException e) {
                log.warn("收口外部执行行失败: executionId={}, statusCode={}, error={}",
                        handle.executionIdStr, statusCode, e.toString());
            }
        }

        broadcastQuietly(handle.turnId);

        if (handle.eventMeta != null) {
            try {
                switch (terminalState) {
                    case COMPLETED -> agentEventListener.onExecutionCompleted(
                            new ExecutionCompleteEvent(handle.executionIdStr, null, handle.eventMeta));
                    case CANCELLED -> agentEventListener.onExecutionCancelled(
                            new ExecutionCancelledEvent(handle.executionIdStr, null, handle.eventMeta));
                    default -> agentEventListener.onExecutionError(
                            new ExecutionErrorEvent(
                                    errorMessage == null ? "外部代理执行失败" : errorMessage,
                                    null, handle.executionIdStr, null, null, handle.eventMeta));
                }
            } catch (RuntimeException e) {
                log.debug("广播外部执行终态事件失败: executionId={}, error={}", handle.executionIdStr, e.toString());
            }
        }
    }

    /** 异常/取消路径静默收口在飞段，不覆盖主异常。 */
    public void finishQuietly(ExternalTurnRecorder recorder, String executionIdStr) {
        if (recorder == null) {
            return;
        }
        try {
            recorder.finish(true);
        } catch (RuntimeException e) {
            log.warn("异常收口时落库外部 ACP 在飞段失败: executionId={}, error={}", executionIdStr, e.toString());
        }
    }

    /** 静默广播轮次快照。 */
    public void broadcastQuietly(Long turnId) {
        if (turnId == null) {
            return;
        }
        try {
            turnViewBroadcaster.broadcastTurn(turnId, BlockEventType.TURN_SNAPSHOT, null);
        } catch (RuntimeException e) {
            log.debug("广播外部轮次快照失败: turnId={}, error={}", turnId, e.toString());
        }
    }
}
