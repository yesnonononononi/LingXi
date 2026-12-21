package com.summit.dp.workflow.infrastructure.tools.sub_agent.delegation;

import com.summit.core.agent.ExecutionState;
import com.summit.core.conversation.event.AgentPartialTextEvent;
import com.summit.core.conversation.event.AgentPartialThinkingEvent;
import com.summit.core.conversation.event.ExecutionCancelledEvent;
import com.summit.core.conversation.event.ExecutionCompleteEvent;
import com.summit.core.conversation.event.ExecutionErrorEvent;
import com.summit.core.conversation.event.ExecutionResumedEvent;
import com.summit.core.conversation.event.ExecutionStartEvent;
import com.summit.core.conversation.event.ExecutionSuspendedEvent;
import com.summit.core.conversation.event.RuntimeEventPublisher;
import com.summit.dp.acp.domain.AcpPeer;
import com.summit.dp.execution.ExecutionEventMetadata;
import com.summit.dp.execution.ExecutionStatusCodes;
import com.summit.dp.execution.application.service.ExecutionCheckpointService;
import com.summit.dp.session.application.service.ConversationTranscriptService;
import com.summit.dp.shared.event.BlockEventType;
import com.summit.dp.turn.application.service.ChatTurnService;
import com.summit.dp.turn.domain.model.ChatTurnStatus;
import com.summit.dp.workflow.application.acp.AcpClient;
import com.summit.dp.workflow.application.chat.SubSessionTurnRecorder;
import com.summit.dp.workflow.application.lifecycle.ExecutionLaunchGateway;
import com.summit.dp.workflow.application.lifecycle.ExecutionLaunchRole;
import com.summit.dp.workflow.application.lifecycle.ExecutionLaunchSpec;
import com.summit.dp.workflow.application.projection.TurnViewBroadcaster;
import com.summit.dp.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import com.summit.dp.workflow.infrastructure.lifecycle.SubExecutionLifecycle;
import com.summit.dp.workflow.infrastructure.listener.agent.AgentEventListener;
import com.summit.dp.workflow.infrastructure.tools.sub_agent.session.SubSessionResolver;
import com.summit.dp.workflow.infrastructure.tools.sub_agent.session.SubSessionTarget;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 外部标准 ACP 子代理的异步协作提交与生命周期编排：
 * 与 {@link AsyncDelegationSubmitter} 完全对称，复用同一套子会话、执行表、业务轮次、
 * SSE 流式事件、块视图投影与主理人终结唤醒机制，不另造并行状态机。
 */
@Slf4j
@Component
public class ExternalAsyncDelegationSubmitter {

    public record ExternalAsyncDelegationTask(
            Long rootSessionId,
            Long numericSubSessionId,
            String parentCwd,
            Long rootExecutionId,
            Long parentTurnId,
            long historyRevision,
            long childExecutionId,
            SubSessionTarget target,
            AcpPeer peer,
            String task,
            String extraPrompt,
            String workDir
    ) {
        public String childExecutionIdStr() {
            return String.valueOf(childExecutionId);
        }
    }

    private final AcpClient acpClient;
    private final SessionExecutionRegistry sessionExecutionRegistry;
    private final SubSessionResolver subSessionResolver;
    private final SubSessionTurnRecorder subSessionTurnRecorder;
    private final ExecutionCheckpointService executionCheckpointService;
    private final ChatTurnService chatTurnService;
    private final ConversationTranscriptService transcriptService;
    private final TurnViewBroadcaster turnViewBroadcaster;
    private final AgentEventListener agentEventListener;
    private final SubExecutionLifecycle subExecutionLifecycle;
    private final ExecutionLaunchGateway executionLaunchGateway;
    private final RuntimeEventPublisher runtimeEventPublisher;
    private final ExecutorService executorService = Executors.newVirtualThreadPerTaskExecutor();

    public ExternalAsyncDelegationSubmitter(AcpClient acpClient,
                                            SessionExecutionRegistry sessionExecutionRegistry,
                                            SubSessionResolver subSessionResolver,
                                            SubSessionTurnRecorder subSessionTurnRecorder,
                                            ExecutionCheckpointService executionCheckpointService,
                                            ChatTurnService chatTurnService,
                                            ConversationTranscriptService transcriptService,
                                            TurnViewBroadcaster turnViewBroadcaster,
                                            AgentEventListener agentEventListener,
                                            SubExecutionLifecycle subExecutionLifecycle,
                                            ExecutionLaunchGateway executionLaunchGateway,
                                            RuntimeEventPublisher runtimeEventPublisher) {
        this.acpClient = acpClient;
        this.sessionExecutionRegistry = sessionExecutionRegistry;
        this.subSessionResolver = subSessionResolver;
        this.subSessionTurnRecorder = subSessionTurnRecorder;
        this.executionCheckpointService = executionCheckpointService;
        this.chatTurnService = chatTurnService;
        this.transcriptService = transcriptService;
        this.turnViewBroadcaster = turnViewBroadcaster;
        this.agentEventListener = agentEventListener;
        this.subExecutionLifecycle = subExecutionLifecycle;
        this.executionLaunchGateway = executionLaunchGateway;
        this.runtimeEventPublisher = runtimeEventPublisher;
    }

    public void submit(ExternalAsyncDelegationTask task) {
        ExecutionLaunchSpec spec;
        try {
            spec = buildLaunchSpec(task);
        } catch (RuntimeException specFailure) {
            revokeChildQuietly(task, specFailure);
            throw specFailure;
        }
        executionLaunchGateway.submit(spec);
    }

    private ExecutionLaunchSpec buildLaunchSpec(ExternalAsyncDelegationTask task) {
        if (task == null || task.numericSubSessionId() == null || task.peer() == null) {
            throw new IllegalArgumentException("外部委派任务参数不完整");
        }
        String executionId = task.childExecutionIdStr();
        return new ExecutionLaunchSpec(
                ExecutionLaunchRole.SUB_AGENT,
                executorService,
                null,
                () -> sessionExecutionRegistry.tryStartChild(executionId),
                () -> {
                    abandonUnstarted(task);
                    log.info("外部子执行未开跑（根已取消）: rootSessionId={}, subSessionId={}, peerKey={}",
                            task.rootSessionId(), task.numericSubSessionId(), task.peer().getPeerKey());
                },
                () -> runExternalChild(task));
    }

    private void revokeChild(ExternalAsyncDelegationTask task) {
        sessionExecutionRegistry.revokeChild(task.rootSessionId(), task.numericSubSessionId(),
                task.childExecutionIdStr());
    }

    /**
     * 未开跑即撤销：除撤销待启动登记外，还要收回工具内预建的那条外部子会话行。
     *
     * <p>复用的行不能删（那是既有归属）。
     */
    private void abandonUnstarted(ExternalAsyncDelegationTask task) {
        revokeChild(task);
        if (task.target() != null && !task.target().reused()) {
            subSessionResolver.discardSubSession(task.numericSubSessionId());
        }
    }

    private void revokeChildQuietly(ExternalAsyncDelegationTask task, RuntimeException cause) {
        try {
            abandonUnstarted(task);
            log.warn("外部子执行启动请求构造失败，已撤销登记: rootSessionId={}, subSessionId={}",
                    task.rootSessionId(), task.numericSubSessionId(), cause);
        } catch (RuntimeException unresolvable) {
            log.error("外部子执行启动请求构造失败且无法撤销登记: task={}", task, cause);
        }
    }

    private void runExternalChild(ExternalAsyncDelegationTask task) {
        Long rootSessionId = task.rootSessionId();
        Long childSessionId = task.numericSubSessionId();
        long childExecutionId = task.childExecutionId();
        String executionIdStr = task.childExecutionIdStr();
        AcpPeer peer = task.peer();

        boolean executionPersisted = false;
        AtomicInteger executionStatus = new AtomicInteger(ExecutionStatusCodes.CREATED);
        Long childTurnId = null;
        Map<String, Object> eventMeta = null;
        ExternalTurnRecorder turnRecorder = null;
        Object stateLock = new Object();
        AtomicBoolean settled = new AtomicBoolean(false);

        try {
            // 外部子会话行已由委派工具在提交前同步建好（含序号与展示名），这里直接落账与开跑。
            childTurnId = subSessionTurnRecorder.recordExternal(
                    rootSessionId, childSessionId, task.parentTurnId(),
                    executionIdStr, peer.effectiveDefaultModel(), task.task());

            // 经统一检查点服务建行并推进到 RUNNING，触发 SessionExecutionStateChanged 广播。
            Instant startedAt = Instant.now();
            executionCheckpointService.save(childExecutionId, childSessionId,
                    ExecutionStatusCodes.CREATED, null, startedAt, null, null);
            executionPersisted = true;
            executionCheckpointService.save(childExecutionId, childSessionId,
                    ExecutionStatusCodes.RUNNING, null, null, startedAt, null);
            executionStatus.set(ExecutionStatusCodes.RUNNING);
            chatTurnService.markRunning(executionIdStr, startedAt, rootSessionId);

            eventMeta = ExecutionEventMetadata.ofSubAgent(
                    rootSessionId, childSessionId, childTurnId, task.parentTurnId(),
                    task.historyRevision(), null, peer.getName());
            agentEventListener.onExecutionStart(new ExecutionStartEvent(executionIdStr, eventMeta));
            turnViewBroadcaster.broadcastTurn(childTurnId, BlockEventType.TURN_SNAPSHOT, null);

            turnRecorder = new ExternalTurnRecorder(
                    runtimeEventPublisher,
                    transcriptService,
                    new ExternalTurnRecorder.TurnScope(
                            rootSessionId, childSessionId, childExecutionId, executionIdStr, childTurnId, eventMeta));
            ExternalTurnRecorder finalTurnRecorder = turnRecorder;
            Map<String, Object> finalMeta = eventMeta;
            Long finalChildTurnId = childTurnId;
            AcpClient.SessionUpdateListener streamListener = new AcpClient.SessionUpdateListener() {
                private final Object textStreamLock = new Object();
                private final Object thinkingStreamLock = new Object();
                private String textResponseId;
                private int textOffset;
                private String thinkingResponseId;
                private int thinkingOffset;

                @Override
                public void onTextChunk(String text) {
                    if (text == null || text.isEmpty()) {
                        return;
                    }
                    synchronized (textStreamLock) {
                        String responseId = finalTurnRecorder.recordText(text);
                        if (responseId == null) {
                            return;
                        }
                        if (!responseId.equals(textResponseId)) {
                            textResponseId = responseId;
                            textOffset = 0;
                        }
                        int offset = textOffset;
                        textOffset += text.length();
                        agentEventListener.onPartialText(new AgentPartialTextEvent(
                                peer.getPeerKey(), executionIdStr, responseId, text,
                                offset, finalMeta, Instant.now()));
                    }
                }

                @Override
                public void onThoughtChunk(String thought) {
                    if (thought == null || thought.isEmpty()) {
                        return;
                    }
                    synchronized (thinkingStreamLock) {
                        String responseId = finalTurnRecorder.recordThought(thought);
                        if (responseId == null) {
                            return;
                        }
                        if (!responseId.equals(thinkingResponseId)) {
                            thinkingResponseId = responseId;
                            thinkingOffset = 0;
                        }
                        int offset = thinkingOffset;
                        thinkingOffset += thought.length();
                        agentEventListener.onPartialThinking(new AgentPartialThinkingEvent(
                                peer.getPeerKey(), executionIdStr, thought,
                                offset, responseId, finalMeta, Instant.now()));
                    }
                }

                @Override
                public void onToolCall(AcpClient.ToolCallUpdate update) {
                    finalTurnRecorder.start(update);
                }

                @Override
                public void onToolCallCompleted(AcpClient.ToolCallUpdate update) {
                    finalTurnRecorder.complete(update);
                }

                @Override
                public void onApprovalWaiting() {
                    boolean transitioned = false;
                    synchronized (stateLock) {
                        if (settled.get() || !sessionExecutionRegistry.tryStartChild(executionIdStr)) {
                            return;
                        }
                        try {
                            executionCheckpointService.save(childExecutionId, childSessionId,
                                    ExecutionStatusCodes.SUSPENDED, null, null, null, null);
                            executionStatus.set(ExecutionStatusCodes.SUSPENDED);
                            chatTurnService.markWaiting(executionIdStr, rootSessionId);
                            transitioned = true;
                        } catch (RuntimeException e) {
                            log.warn("外部 ACP 子执行切入等待审批状态失败: executionId={}, error={}", executionIdStr, e.toString());
                        }
                    }
                    if (transitioned) {
                        try {
                            turnViewBroadcaster.broadcastTurn(finalChildTurnId, BlockEventType.TURN_SNAPSHOT, null);
                            agentEventListener.onExecutionSuspended(new ExecutionSuspendedEvent(executionIdStr, finalMeta));
                        } catch (RuntimeException e) {
                            log.debug("广播外部 ACP 子执行挂起事件失败: executionId={}, error={}", executionIdStr, e.toString());
                        }
                    }
                }

                @Override
                public void onApprovalResumed() {
                    boolean resumed = false;
                    synchronized (stateLock) {
                        if (settled.get() || !sessionExecutionRegistry.tryStartChild(executionIdStr)) {
                            return;
                        }
                        if (executionStatus.get() == ExecutionStatusCodes.SUSPENDED) {
                            try {
                                executionCheckpointService.save(childExecutionId, childSessionId,
                                        ExecutionStatusCodes.RUNNING, null, null, null, null);
                                executionStatus.set(ExecutionStatusCodes.RUNNING);
                                chatTurnService.markRunning(executionIdStr, Instant.now(), rootSessionId);
                                resumed = true;
                            } catch (RuntimeException e) {
                                log.warn("外部 ACP 子执行从等待审批恢复运行态失败: executionId={}, error={}", executionIdStr, e.toString());
                            }
                        }
                    }
                    if (resumed) {
                        try {
                            turnViewBroadcaster.broadcastTurn(finalChildTurnId, BlockEventType.TURN_SNAPSHOT, null);
                            agentEventListener.onExecutionResumed(new ExecutionResumedEvent(executionIdStr, finalMeta));
                        } catch (RuntimeException e) {
                            log.debug("广播外部 ACP 子执行恢复事件失败: executionId={}, error={}", executionIdStr, e.toString());
                        }
                    }
                }
            };

            String promptText = buildPromptText(task.task(), task.extraPrompt());
            AcpClient.PromptOutcome outcome = acpClient.prompt(new AcpClient.PromptCommand(
                    rootSessionId, childSessionId, childExecutionId, childTurnId,
                    peer, task.workDir(), promptText, streamListener));

            ExecutionState terminalState;
            String errorMessage = null;
            boolean slotCancelled = !sessionExecutionRegistry.tryStartChild(executionIdStr);
            if (outcome.isCancelled() || slotCancelled) {
                terminalState = ExecutionState.CANCELLED;
            } else if (!outcome.isSuccess()) {
                terminalState = ExecutionState.FAILED;
                errorMessage = blankToNull(outcome.errorMessage());
                if (errorMessage == null) {
                    errorMessage = "外部代理执行失败(stopReason=" + outcome.stopReason() + ")";
                }
            } else {
                terminalState = ExecutionState.COMPLETED;
            }

            String outputText = blankToNull(outcome.output());
            if (terminalState == ExecutionState.COMPLETED) {
                turnRecorder.finish(false);
            } else {
                finishQuietly(turnRecorder, executionIdStr);
            }

            settleTerminal(task, executionStatus, stateLock, settled, childTurnId, eventMeta, terminalState, errorMessage, outputText);
        } catch (RuntimeException e) {
            boolean slotCancelled = !sessionExecutionRegistry.tryStartChild(executionIdStr);
            log.warn("外部 ACP 异步子执行{}: rootSessionId={}, subSessionId={}, peerKey={}, error={}",
                    slotCancelled ? "已取消" : "失败", rootSessionId, childSessionId, peer.getPeerKey(), e.toString());
            if (!executionPersisted) {
                subExecutionLifecycle.abandonChild(rootSessionId, childSessionId, executionIdStr, task.rootExecutionId());
            } else if (slotCancelled) {
                finishQuietly(turnRecorder, executionIdStr);
                settleTerminal(task, executionStatus, stateLock, settled, childTurnId, eventMeta, ExecutionState.CANCELLED, null, null);
            } else {
                finishQuietly(turnRecorder, executionIdStr);
                String errorMessage = e.getMessage() != null && !e.getMessage().isBlank() ? e.getMessage() : e.toString();
                settleTerminal(task, executionStatus, stateLock, settled, childTurnId, eventMeta, ExecutionState.FAILED, errorMessage, null);
            }
        } catch (Error error) {
            log.error("外部 ACP 异步子执行发生严重错误: rootSessionId={}, subSessionId={}, peerKey={}",
                    rootSessionId, childSessionId, peer.getPeerKey(), error);
            if (!executionPersisted) {
                subExecutionLifecycle.abandonChild(rootSessionId, childSessionId, executionIdStr, task.rootExecutionId());
            } else {
                finishQuietly(turnRecorder, executionIdStr);
                settleTerminal(task, executionStatus, stateLock, settled, childTurnId, eventMeta, ExecutionState.FAILED, error.toString(), null);
            }
            throw error;
        } finally {
            sessionExecutionRegistry.forceRelease(executionIdStr);
        }
    }

    private static void finishQuietly(ExternalTurnRecorder recorder, String executionIdStr) {
        if (recorder == null) {
            return;
        }
        try {
            recorder.finish(true);
        } catch (RuntimeException e) {
            log.warn("异常收口时落库外部 ACP 在飞段失败: executionId={}, error={}", executionIdStr, e.toString());
        }
    }

    private void settleTerminal(ExternalAsyncDelegationTask task,
                                AtomicInteger executionStatus,
                                Object stateLock,
                                AtomicBoolean settled,
                                Long childTurnId,
                                Map<String, Object> eventMeta,
                                ExecutionState terminalState,
                                String errorMessage,
                                String finalText) {
        Long rootSessionId = task.rootSessionId();
        Long childSessionId = task.numericSubSessionId();
        long childExecutionId = task.childExecutionId();
        String executionIdStr = task.childExecutionIdStr();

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

        synchronized (stateLock) {
            settled.set(true);
            try {
                if (terminalState == ExecutionState.FAILED && errorMessage != null) {
                    chatTurnService.recordFailureReason(executionIdStr, errorMessage, rootSessionId);
                }
                chatTurnService.markTerminal(executionIdStr, turnStatus, null, null, null, Instant.now(), rootSessionId);
            } catch (RuntimeException e) {
                log.warn("收口外部子轮次失败: executionId={}, status={}, error={}", executionIdStr, turnStatus, e.toString());
            }

            try {
                executionCheckpointService.save(childExecutionId, childSessionId,
                        statusCode, null, null, null, Instant.now());
                executionStatus.set(statusCode);
                executionCheckpointService.clearClosurePending(childExecutionId);
            } catch (RuntimeException e) {
                log.warn("收口外部子执行行失败: executionId={}, statusCode={}, error={}", executionIdStr, statusCode, e.toString());
            }
        }

        if (childTurnId != null) {
            try {
                turnViewBroadcaster.broadcastTurn(childTurnId, BlockEventType.TURN_SNAPSHOT, null);
            } catch (RuntimeException e) {
                log.debug("广播外部子轮次终态快照失败: turnId={}, error={}", childTurnId, e.toString());
            }
        }

        if (eventMeta != null) {
            try {
                switch (terminalState) {
                    case COMPLETED -> agentEventListener.onExecutionCompleted(
                            new ExecutionCompleteEvent(executionIdStr, null, eventMeta));
                    case CANCELLED -> agentEventListener.onExecutionCancelled(
                            new ExecutionCancelledEvent(executionIdStr, eventMeta));
                    default -> agentEventListener.onExecutionError(
                            new ExecutionErrorEvent(
                                    errorMessage == null ? "外部代理执行失败" : errorMessage,
                                    null,
                                    executionIdStr,
                                    eventMeta));
                }
            } catch (RuntimeException e) {
                log.debug("广播外部子执行终态事件失败: executionId={}, error={}", executionIdStr, e.toString());
            }
        }

        subExecutionLifecycle.onExternalFinished(
                rootSessionId,
                task.rootExecutionId(),
                childSessionId,
                childExecutionId,
                task.peer().getPeerKey(),
                task.peer().getName(),
                terminalState,
                errorMessage,
                finalText);
    }

    private static String buildPromptText(String task, String extraPrompt) {
        String trimmedTask = task == null ? "" : task.trim();
        if (extraPrompt == null || extraPrompt.isBlank()) {
            return trimmedTask;
        }
        return trimmedTask + "\n\n" + extraPrompt.trim();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    @PreDestroy
    public void close() {
        executorService.shutdownNow();
    }
}
