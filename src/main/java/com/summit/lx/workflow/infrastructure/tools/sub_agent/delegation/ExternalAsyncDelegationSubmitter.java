package com.summit.lx.workflow.infrastructure.tools.sub_agent.delegation;

import com.summit.core.agent.ExecutionState;
import com.summit.core.conversation.event.ExecutionStartEvent;
import com.summit.core.conversation.event.RuntimeEventPublisher;
import com.summit.lx.acp.application.port.AcpClient;
import com.summit.lx.acp.domain.AcpPeer;
import com.summit.lx.execution.ExecutionEventMetadata;
import com.summit.lx.execution.ExecutionStatusCodes;
import com.summit.lx.execution.application.service.ExecutionCheckpointService;
import com.summit.lx.session.application.service.ConversationTranscriptService;
import com.summit.lx.turn.application.service.ChatTurnService;
import com.summit.lx.workflow.application.acp.ExternalTurnLifecycle;
import com.summit.lx.workflow.application.chat.SubSessionTurnRecorder;
import com.summit.lx.workflow.application.lifecycle.ExecutionLaunchGateway;
import com.summit.lx.workflow.application.lifecycle.ExecutionLaunchSpec;
import com.summit.lx.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import com.summit.lx.workflow.infrastructure.lifecycle.SubExecutionLifecycle;
import com.summit.lx.workflow.infrastructure.listener.agent.AgentEventListener;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.session.SubSessionResolver;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.session.SubSessionTarget;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 外部标准 ACP 子代理的异步协作提交与生命周期编排：
 * 与 {@link AsyncDelegationSubmitter} 完全对称，审批挂起/恢复与终态落账统一复用
 * {@link ExternalTurnLifecycle}，不另造并行状态机。
 */
@Slf4j
@Component
public class ExternalAsyncDelegationSubmitter {

    /**
     * 一次外部 ACP 子代理委派任务。
     *
     * <p>{@code systemPrefix} 是首轮系统前缀（渲染语法 + 该 Agent 人设），只在新建远端会话首轮前置；
     * 空或 {@code null} 则本链路不注入。</p>
     */
    public record ExternalAsyncDelegationTask(
            Long rootSessionId,
            Long numericSubSessionId,
            String parentCwd,
            Long rootExecutionId,
            Long parentTurnId,
            long historyRevision,
            long childExecutionId,
            Long agentId,
            SubSessionTarget target,
            AcpPeer peer,
            String task,
            String extraPrompt,
            String workDir,
            String systemPrefix
    ) {
        public ExternalAsyncDelegationTask(Long rootSessionId,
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
                                           String workDir,
                                           String systemPrefix) {
            this(rootSessionId, numericSubSessionId, parentCwd, rootExecutionId, parentTurnId,
                    historyRevision, childExecutionId, null, target, peer, task, extraPrompt, workDir, systemPrefix);
        }

        public String childExecutionIdStr() {
            return String.valueOf(childExecutionId);
        }
    }

    private final AcpClient acpClient;
    private final SessionExecutionRegistry sessionExecutionRegistry;
    /** 启动编排骨架：与本地子代理提交器共用准入、启动请求构造与未开跑撤销。 */
    private final DelegationLaunchSupport launchSupport;
    private final SubSessionTurnRecorder subSessionTurnRecorder;
    private final ExecutionCheckpointService executionCheckpointService;
    private final ChatTurnService chatTurnService;
    private final ConversationTranscriptService transcriptService;
    private final AgentEventListener agentEventListener;
    private final SubExecutionLifecycle subExecutionLifecycle;
    private final ExecutionLaunchGateway executionLaunchGateway;
    private final RuntimeEventPublisher runtimeEventPublisher;
    private final ExternalTurnLifecycle turnLifecycle;
    private final ExecutorService executorService = Executors.newVirtualThreadPerTaskExecutor();

    public ExternalAsyncDelegationSubmitter(AcpClient acpClient,
                                            SessionExecutionRegistry sessionExecutionRegistry,
                                            SubSessionResolver subSessionResolver,
                                            SubSessionTurnRecorder subSessionTurnRecorder,
                                            ExecutionCheckpointService executionCheckpointService,
                                            ChatTurnService chatTurnService,
                                            ConversationTranscriptService transcriptService,
                                            AgentEventListener agentEventListener,
                                            SubExecutionLifecycle subExecutionLifecycle,
                                            ExecutionLaunchGateway executionLaunchGateway,
                                            RuntimeEventPublisher runtimeEventPublisher,
                                            ExternalTurnLifecycle turnLifecycle) {
        this.acpClient = acpClient;
        this.sessionExecutionRegistry = sessionExecutionRegistry;
        this.launchSupport = new DelegationLaunchSupport(sessionExecutionRegistry, subSessionResolver);
        this.subSessionTurnRecorder = subSessionTurnRecorder;
        this.executionCheckpointService = executionCheckpointService;
        this.chatTurnService = chatTurnService;
        this.transcriptService = transcriptService;
        this.agentEventListener = agentEventListener;
        this.subExecutionLifecycle = subExecutionLifecycle;
        this.executionLaunchGateway = executionLaunchGateway;
        this.runtimeEventPublisher = runtimeEventPublisher;
        this.turnLifecycle = turnLifecycle;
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
        return launchSupport.launchSpec(task.childExecutionIdStr(), executorService, task.rootSessionId(),
                task.numericSubSessionId(), task.target(), () -> runExternalChild(task), "外部子执行");
    }

    private void revokeChildQuietly(ExternalAsyncDelegationTask task, RuntimeException cause) {
        if (task == null) {
            log.error("外部子执行启动请求构造失败且无法撤销登记: task=null", cause);
            return;
        }
        launchSupport.revokeQuietly(task.rootSessionId(), task.numericSubSessionId(), task.childExecutionIdStr(),
                task.target(), cause, "外部子执行");
    }

    private void runExternalChild(ExternalAsyncDelegationTask task) {
        Long rootSessionId = task.rootSessionId();
        Long childSessionId = task.numericSubSessionId();
        long childExecutionId = task.childExecutionId();
        String executionIdStr = task.childExecutionIdStr();
        AcpPeer peer = task.peer();

        boolean executionPersisted = false;
        // 必须在 executionPersisted 置位之前构造句柄，确保 save(CREATED) 之后的任何窗口抛异常都能完整落终态。
        ExternalTurnLifecycle.TurnHandle handle = new ExternalTurnLifecycle.TurnHandle(
                rootSessionId, childSessionId, childExecutionId, executionIdStr);
        ExternalTurnRecorder turnRecorder = null;

        try {
            // 外部子会话行已由委派工具在提交前同步建好（含序号与展示名），这里直接落账与开跑。
            Long childTurnId = subSessionTurnRecorder.recordExternal(
                    rootSessionId, childSessionId, task.parentTurnId(),
                    executionIdStr, peer.effectiveDefaultModel(), task.task());
            handle.attachTurnId(childTurnId);

            Instant startedAt = Instant.now();
            executionCheckpointService.save(ExecutionCheckpointService.CheckpointWrite.withoutBody(
                    childExecutionId, childSessionId, ExecutionStatusCodes.CREATED, startedAt, null, null));
            executionPersisted = true;
            executionCheckpointService.save(ExecutionCheckpointService.CheckpointWrite.withoutBody(
                    childExecutionId, childSessionId, ExecutionStatusCodes.RUNNING, null, startedAt, null));
            chatTurnService.markRunning(executionIdStr, startedAt, rootSessionId);

            Map<String, Object> eventMeta = ExecutionEventMetadata.ofSubAgent(
                    rootSessionId, childSessionId, childTurnId, task.parentTurnId(),
                    task.historyRevision(), task.agentId(), peer.getName());
            handle.attachEventMeta(eventMeta);

            agentEventListener.onExecutionStart(new ExecutionStartEvent(executionIdStr, eventMeta));
            turnLifecycle.broadcastQuietly(childTurnId);

            turnRecorder = ExternalTurnRecorder.builder()
                    .runtimeEvents(runtimeEventPublisher)
                    .streamListener(agentEventListener)
                    .transcriptService(transcriptService)
                    .scope(new ExternalTurnRecorder.TurnScope(
                            rootSessionId, childSessionId, childExecutionId, executionIdStr,
                            childTurnId, peer.getPeerKey(), eventMeta))
                    .build();
            AcpClient.SessionUpdateListener streamListener = turnLifecycle.createStreamListener(
                    handle, turnRecorder, () -> sessionExecutionRegistry.tryStartChild(executionIdStr));

            String promptText = buildPromptText(task.task(), task.extraPrompt());
            // 前缀只在本子会话新建远端会话首轮生效（StdioAcpClient 按会话键记「已注入」）；
            // 不注入 MCP 声明：委派子会话没有本地邮箱与协作工具，只拿渲染语法与人设。
            AcpClient.SessionBootstrap bootstrap = new AcpClient.SessionBootstrap(List.of(), task.systemPrefix());
            AcpClient.PromptOutcome outcome = acpClient.prompt(new AcpClient.PromptCommand(
                    rootSessionId, childSessionId, childExecutionId, childTurnId,
                    peer, task.workDir(), promptText, streamListener), bootstrap);
            if (outcome.isRebuiltLost()) {
                turnLifecycle.recordRebuiltNotice(handle);
            }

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
                turnLifecycle.finishQuietly(turnRecorder, executionIdStr);
            }

            settleChildTerminal(task, handle, terminalState, errorMessage, outputText);
        } catch (RuntimeException e) {
            boolean slotCancelled = !sessionExecutionRegistry.tryStartChild(executionIdStr);
            log.warn("外部 ACP 异步子执行{}: rootSessionId={}, subSessionId={}, peerKey={}, error={}",
                    slotCancelled ? "已取消" : "失败", rootSessionId, childSessionId, peer.getPeerKey(), e.toString());
            if (!executionPersisted) {
                subExecutionLifecycle.abandonChild(rootSessionId, childSessionId, executionIdStr, task.rootExecutionId());
            } else if (slotCancelled) {
                turnLifecycle.finishQuietly(turnRecorder, executionIdStr);
                settleChildTerminal(task, handle, ExecutionState.CANCELLED, null, null);
            } else {
                turnLifecycle.finishQuietly(turnRecorder, executionIdStr);
                String errorMessage = e.getMessage() != null && !e.getMessage().isBlank() ? e.getMessage() : e.toString();
                settleChildTerminal(task, handle, ExecutionState.FAILED, errorMessage, null);
            }
        } catch (Error error) {
            log.error("外部 ACP 异步子执行发生严重错误: rootSessionId={}, subSessionId={}, peerKey={}",
                    rootSessionId, childSessionId, peer.getPeerKey(), error);
            if (!executionPersisted) {
                subExecutionLifecycle.abandonChild(rootSessionId, childSessionId, executionIdStr, task.rootExecutionId());
            } else {
                turnLifecycle.finishQuietly(turnRecorder, executionIdStr);
                settleChildTerminal(task, handle, ExecutionState.FAILED, error.toString(), null);
            }
            throw error;
        } finally {
            sessionExecutionRegistry.forceRelease(executionIdStr);
        }
    }

    private void settleChildTerminal(ExternalAsyncDelegationTask task,
                                     ExternalTurnLifecycle.TurnHandle handle,
                                     ExecutionState terminalState,
                                     String errorMessage,
                                     String finalText) {
        turnLifecycle.settleTerminal(handle, terminalState, errorMessage);
        subExecutionLifecycle.onExternalFinished(
                task.rootSessionId(),
                task.rootExecutionId(),
                task.numericSubSessionId(),
                task.childExecutionId(),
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
