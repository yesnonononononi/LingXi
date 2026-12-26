package com.summit.lx.workflow.application.chat;

import com.summit.core.agent.ExecutionState;
import com.summit.core.agent.Image;
import com.summit.core.conversation.event.ExecutionCancelledEvent;
import com.summit.core.conversation.event.ExecutionCompleteEvent;
import com.summit.core.conversation.event.ExecutionErrorEvent;
import com.summit.core.conversation.event.ExecutionResumedEvent;
import com.summit.core.conversation.event.ExecutionStartEvent;
import com.summit.core.conversation.event.ExecutionSuspendedEvent;
import com.summit.core.conversation.event.RuntimeEventPublisher;
import com.summit.lx.acp.application.port.AcpClient;
import com.summit.lx.acp.domain.AcpPeer;
import com.summit.lx.execution.ExecutionEventMetadata;
import com.summit.lx.execution.ExecutionStatusCodes;
import com.summit.lx.execution.application.service.ExecutionCheckpointService;
import com.summit.lx.session.application.convert.UserImageViewAssembler;
import com.summit.lx.session.application.service.ConversationTranscriptService;
import com.summit.lx.shared.event.BlockEventType;
import com.summit.lx.turn.application.service.ChatTurnService;
import com.summit.lx.turn.domain.model.ChatTurnStatus;
import com.summit.lx.workflow.application.projection.TurnViewBroadcaster;
import com.summit.lx.workflow.infrastructure.harness.ExecutionIdentity;
import com.summit.lx.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import com.summit.lx.workflow.infrastructure.listener.agent.AgentEventListener;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.delegation.ExternalTurnRecorder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 外部智能体（{@code AgentKind.EXTERNAL}）根会话执行器。
 *
 * <p>由 {@link PreparedChatExecutor} 在应用路由层按 {@code context.isExternal()} 分发调用，
 * 与本地 {@code SubAgent} 共用同一套根会话单飞锁、待发送队列、轮次转录、SSE 块视图与审批卡片机制。</p>
 */
@Slf4j
@Component
public class ExternalRootExecutor {

    private final AcpClient acpClient;
    private final SessionExecutionRegistry sessionExecutionRegistry;
    private final ExecutionCheckpointService executionCheckpointService;
    private final ChatTurnService chatTurnService;
    private final ConversationTranscriptService transcriptService;
    private final TurnViewBroadcaster turnViewBroadcaster;
    private final AgentEventListener agentEventListener;
    private final RuntimeEventPublisher runtimeEventPublisher;

    @Autowired
    public ExternalRootExecutor(@Autowired(required = false) AcpClient acpClient,
                                SessionExecutionRegistry sessionExecutionRegistry,
                                ExecutionCheckpointService executionCheckpointService,
                                ChatTurnService chatTurnService,
                                ConversationTranscriptService transcriptService,
                                TurnViewBroadcaster turnViewBroadcaster,
                                AgentEventListener agentEventListener,
                                RuntimeEventPublisher runtimeEventPublisher) {
        this.acpClient = acpClient;
        this.sessionExecutionRegistry = sessionExecutionRegistry;
        this.executionCheckpointService = executionCheckpointService;
        this.chatTurnService = chatTurnService;
        this.transcriptService = transcriptService;
        this.turnViewBroadcaster = turnViewBroadcaster;
        this.agentEventListener = agentEventListener;
        this.runtimeEventPublisher = runtimeEventPublisher;
    }

    /** 受理事务内登记外部根执行行（CREATED），确保轮次、用户消息与执行行同事务提交。 */
    public void admitExecution(RuntimeContext context) {
        ExecutionContext ec = context.executionContext();
        Long executionId = ExecutionIdentity.numericOrNull(ec.executionId());
        if (executionId == null) {
            throw new IllegalStateException("外部根执行缺少数字 executionId: " + ec.executionId());
        }
        executionCheckpointService.save(executionId, ec.sessionId(),
                ExecutionStatusCodes.CREATED, null, Instant.now(), null, null);
    }

    /** 执行一轮外部 ACP 根会话对话并返回终态。 */
    public ExecutionState run(RuntimeContext context) {
        ExecutionContext ec = context.executionContext();
        long sessionId = ec.sessionId();
        long rootSessionId = ec.rootSessionId();
        String executionIdStr = ec.executionId();
        long executionId = Long.parseLong(executionIdStr);
        Long turnId = context.turnId();
        AcpPeer peer = context.externalPeer();
        long historyRevision = context.session() != null && context.session().getHistoryRevision() != null
                ? context.session().getHistoryRevision() : 1L;

        AtomicInteger executionStatus = new AtomicInteger(ExecutionStatusCodes.CREATED);
        Object stateLock = new Object();
        AtomicBoolean settled = new AtomicBoolean(false);
        Map<String, Object> eventMeta = ExecutionEventMetadata.of(
                rootSessionId, sessionId, turnId, null, historyRevision);
        ExternalTurnRecorder turnRecorder = null;

        try {
            if (acpClient == null) {
                throw new IllegalStateException("外部 ACP 客户端未就绪");
            }
            if (peer == null) {
                throw new IllegalStateException("外部根执行缺少目标 ACP 节点配置");
            }

            Instant startedAt = Instant.now();
            executionCheckpointService.save(executionId, sessionId,
                    ExecutionStatusCodes.RUNNING, null, null, startedAt, null);
            executionStatus.set(ExecutionStatusCodes.RUNNING);
            chatTurnService.markRunning(executionIdStr, startedAt, rootSessionId);

            agentEventListener.onExecutionStart(new ExecutionStartEvent(executionIdStr, eventMeta));
            if (turnId != null) {
                turnViewBroadcaster.broadcastTurn(turnId, BlockEventType.TURN_SNAPSHOT, null);
            }

            turnRecorder = ExternalTurnRecorder.builder()
                    .runtimeEvents(runtimeEventPublisher)
                    .streamListener(agentEventListener)
                    .transcriptService(transcriptService)
                    .scope(new ExternalTurnRecorder.TurnScope(
                            rootSessionId, sessionId, executionId, executionIdStr,
                            turnId, peer.getPeerKey(), eventMeta))
                    .build();
            ExternalTurnRecorder finalRecorder = turnRecorder;

            AcpClient.SessionUpdateListener streamListener = new AcpClient.SessionUpdateListener() {
                @Override
                public void onTextChunk(String text) {
                    finalRecorder.recordText(text);
                }

                @Override
                public void onThoughtChunk(String thought) {
                    finalRecorder.recordThought(thought);
                }

                @Override
                public void onToolCall(AcpClient.ToolCallUpdate update) {
                    finalRecorder.start(update);
                }

                @Override
                public void onToolCallCompleted(AcpClient.ToolCallUpdate update) {
                    finalRecorder.complete(update);
                }

                @Override
                public void onApprovalWaiting() {
                    boolean transitioned = false;
                    synchronized (stateLock) {
                        if (settled.get() || sessionExecutionRegistry.isAdmissionStopped(rootSessionId, executionIdStr)) {
                            return;
                        }
                        try {
                            executionCheckpointService.save(executionId, sessionId,
                                    ExecutionStatusCodes.SUSPENDED, null, null, null, null);
                            executionStatus.set(ExecutionStatusCodes.SUSPENDED);
                            chatTurnService.markWaiting(executionIdStr, rootSessionId);
                            transitioned = true;
                        } catch (RuntimeException e) {
                            log.warn("外部 ACP 根执行切入等待审批失败: executionId={}, error={}", executionIdStr, e.toString());
                        }
                    }
                    if (transitioned) {
                        broadcastQuietly(turnId);
                        try {
                            agentEventListener.onExecutionSuspended(new ExecutionSuspendedEvent(executionIdStr, eventMeta));
                        } catch (RuntimeException e) {
                            log.debug("广播外部 ACP 根执行挂起事件失败: executionId={}, error={}", executionIdStr, e.toString());
                        }
                    }
                }

                @Override
                public void onApprovalResumed() {
                    boolean resumed = false;
                    synchronized (stateLock) {
                        if (settled.get() || sessionExecutionRegistry.isAdmissionStopped(rootSessionId, executionIdStr)) {
                            return;
                        }
                        if (executionStatus.get() == ExecutionStatusCodes.SUSPENDED) {
                            try {
                                executionCheckpointService.save(executionId, sessionId,
                                        ExecutionStatusCodes.RUNNING, null, null, null, null);
                                executionStatus.set(ExecutionStatusCodes.RUNNING);
                                chatTurnService.markRunning(executionIdStr, Instant.now(), rootSessionId);
                                resumed = true;
                            } catch (RuntimeException e) {
                                log.warn("外部 ACP 根执行恢复运行态失败: executionId={}, error={}", executionIdStr, e.toString());
                            }
                        }
                    }
                    if (resumed) {
                        broadcastQuietly(turnId);
                        try {
                            agentEventListener.onExecutionResumed(new ExecutionResumedEvent(executionIdStr, eventMeta));
                        } catch (RuntimeException e) {
                            log.debug("广播外部 ACP 根执行恢复事件失败: executionId={}, error={}", executionIdStr, e.toString());
                        }
                    }
                }
            };

            String promptText = extractPromptText(context);
            List<AcpClient.PromptImage> promptImages = extractPromptImages(context);
            AcpClient.PromptOutcome outcome = acpClient.prompt(new AcpClient.PromptCommand(
                    rootSessionId, sessionId, executionId, turnId,
                    peer, ec.cwd(), promptText, promptImages, streamListener));

            ExecutionState terminalState;
            String errorMessage = null;
            boolean cancelled = sessionExecutionRegistry.isAdmissionStopped(rootSessionId, executionIdStr);
            if (outcome.isCancelled() || cancelled) {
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

            if (terminalState == ExecutionState.COMPLETED) {
                turnRecorder.finish(false);
            } else {
                finishQuietly(turnRecorder, executionIdStr);
            }

            settleTerminal(rootSessionId, sessionId, executionId, executionIdStr, turnId,
                    executionStatus, stateLock, settled, eventMeta, terminalState, errorMessage);
            return terminalState;
        } catch (RuntimeException e) {
            boolean cancelled = sessionExecutionRegistry.isAdmissionStopped(rootSessionId, executionIdStr);
            log.warn("外部 ACP 根执行{}: sessionId={}, executionId={}, error={}",
                    cancelled ? "已取消" : "失败", sessionId, executionIdStr, e.toString());
            finishQuietly(turnRecorder, executionIdStr);
            if (cancelled) {
                settleTerminal(rootSessionId, sessionId, executionId, executionIdStr, turnId,
                        executionStatus, stateLock, settled, eventMeta, ExecutionState.CANCELLED, null);
                return ExecutionState.CANCELLED;
            }
            String errorMessage = e.getMessage() != null && !e.getMessage().isBlank() ? e.getMessage() : e.toString();
            settleTerminal(rootSessionId, sessionId, executionId, executionIdStr, turnId,
                    executionStatus, stateLock, settled, eventMeta, ExecutionState.FAILED, errorMessage);
            return ExecutionState.FAILED;
        } catch (Error error) {
            log.error("外部 ACP 根执行发生严重错误: sessionId={}, executionId={}", sessionId, executionIdStr, error);
            finishQuietly(turnRecorder, executionIdStr);
            settleTerminal(rootSessionId, sessionId, executionId, executionIdStr, turnId,
                    executionStatus, stateLock, settled, eventMeta, ExecutionState.FAILED, error.toString());
            throw error;
        }
    }

    private void settleTerminal(long rootSessionId, long sessionId, long executionId, String executionIdStr,
                                Long turnId, AtomicInteger executionStatus, Object stateLock, AtomicBoolean settled,
                                Map<String, Object> eventMeta, ExecutionState terminalState, String errorMessage) {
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
                log.warn("收口外部根轮次失败: executionId={}, status={}, error={}", executionIdStr, turnStatus, e.toString());
            }
            try {
                executionCheckpointService.save(executionId, sessionId,
                        statusCode, null, null, null, Instant.now());
                executionStatus.set(statusCode);
                executionCheckpointService.clearClosurePending(executionId);
            } catch (RuntimeException e) {
                log.warn("收口外部根执行行失败: executionId={}, statusCode={}, error={}", executionIdStr, statusCode, e.toString());
            }
        }

        broadcastQuietly(turnId);

        try {
            switch (terminalState) {
                case COMPLETED -> agentEventListener.onExecutionCompleted(
                        new ExecutionCompleteEvent(executionIdStr, null, eventMeta));
                case CANCELLED -> agentEventListener.onExecutionCancelled(
                        new ExecutionCancelledEvent(executionIdStr, null, eventMeta));
                default -> agentEventListener.onExecutionError(
                        new ExecutionErrorEvent(
                                errorMessage == null ? "外部代理执行失败" : errorMessage,
                                null, executionIdStr, null, null, eventMeta));
            }
        } catch (RuntimeException e) {
            log.debug("广播外部根执行终态事件失败: executionId={}, error={}", executionIdStr, e.toString());
        }
    }

    private void broadcastQuietly(Long turnId) {
        if (turnId == null) {
            return;
        }
        try {
            turnViewBroadcaster.broadcastTurn(turnId, BlockEventType.TURN_SNAPSHOT, null);
        } catch (RuntimeException e) {
            log.debug("广播外部根轮次快照失败: turnId={}, error={}", turnId, e.toString());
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

    private static String extractPromptText(RuntimeContext context) {
        if (context == null || context.pendingUserMessage() == null || context.pendingUserMessage().text() == null) {
            return "";
        }
        return context.pendingUserMessage().text();
    }

    private static List<AcpClient.PromptImage> extractPromptImages(RuntimeContext context) {
        if (context == null || context.pendingUserMessage() == null) {
            return List.of();
        }
        List<Image> images = UserImageViewAssembler.resolveImages(context.pendingUserMessage());
        if (images.isEmpty()) {
            return List.of();
        }
        List<AcpClient.PromptImage> result = new ArrayList<>(images.size());
        for (Image image : images) {
            if (image == null || image.getBase64Data() == null || image.getBase64Data().isBlank()
                    || image.mimeType() == null || image.mimeType().isBlank()) {
                continue;
            }
            String uri = image.getUrl() != null ? image.getUrl().toString() : null;
            result.add(new AcpClient.PromptImage(image.getBase64Data(), image.mimeType(), uri));
        }
        return result;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
