package com.summit.lx.workflow.application.chat;

import com.summit.core.agent.ExecutionState;
import com.summit.core.agent.Image;
import com.summit.core.conversation.event.ExecutionStartEvent;
import com.summit.core.conversation.event.RuntimeEventPublisher;
import com.summit.lx.acp.application.AcpPeerRegistryService;
import com.summit.lx.acp.application.port.AcpClient;
import com.summit.lx.acp.domain.AcpPeer;
import com.summit.lx.agent.application.service.AgentService;
import com.summit.lx.agent.application.vo.AgentVO;
import com.summit.lx.agent.domain.model.AgentKind;
import com.summit.lx.execution.ExecutionEventMetadata;
import com.summit.lx.execution.ExecutionStatusCodes;
import com.summit.lx.execution.application.service.ExecutionCheckpointService;
import com.summit.lx.session.application.convert.UserImageViewAssembler;
import com.summit.lx.session.application.service.ConversationTranscriptService;
import com.summit.lx.shared.model.AgentPermissionMode;
import com.summit.lx.team.application.service.TeamService;
import com.summit.lx.team.application.vo.TeamVO;
import com.summit.lx.turn.application.service.ChatTurnService;
import com.summit.lx.user_configs.application.service.SettingsProvider;
import com.summit.lx.user_configs.application.vo.SettingsView;
import com.summit.lx.workflow.application.acp.ExternalTeamMcpRegistry;
import com.summit.lx.workflow.application.acp.ExternalTeamMcpRegistry.CollaborationScope;
import com.summit.lx.workflow.application.acp.ExternalTurnLifecycle;
import com.summit.lx.workflow.application.input.ExternalAutoRoundPolicy;
import com.summit.lx.workflow.application.input.PendingInputTexts;
import com.summit.lx.workflow.application.runtime.RootAgentExecutionStrategy;
import com.summit.lx.workflow.infrastructure.harness.ExecutionIdentity;
import com.summit.lx.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import com.summit.lx.workflow.infrastructure.listener.agent.AgentEventListener;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.delegation.ExternalTurnRecorder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.web.context.WebServerApplicationContext;
import org.springframework.boot.web.server.WebServer;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 外部智能体（{@link AgentKind#EXTERNAL}）根会话执行策略。
 *
 * <p>实现 {@link RootAgentExecutionStrategy} 并由路由器按分类分发，
 * 审批挂起/恢复与终态落账统一委托给 {@link ExternalTurnLifecycle}。</p>
 */
@Slf4j
@Component
public class ExternalRootExecutor implements RootAgentExecutionStrategy {

    private static final Set<AgentKind> SUPPORTED = EnumSet.of(AgentKind.EXTERNAL);

    private final AcpClient acpClient;
    private final SessionExecutionRegistry sessionExecutionRegistry;
    private final ExecutionCheckpointService executionCheckpointService;
    private final ChatTurnService chatTurnService;
    private final ConversationTranscriptService transcriptService;
    private final AgentEventListener agentEventListener;
    private final RuntimeEventPublisher runtimeEventPublisher;
    private final ExternalTurnLifecycle turnLifecycle;
    @Autowired(required = false)
    private TeamService teamService;
    @Autowired(required = false)
    private AgentService agentService;
    @Autowired(required = false)
    private SettingsProvider settingsProvider;
    @Autowired(required = false)
    private AcpPeerRegistryService acpPeerRegistryService;
    @Autowired(required = false)
    private ExternalTeamMcpRegistry teamMcpRegistry;
    @Autowired
    private ExternalAutoRoundPolicy externalAutoRounds;
    @Autowired(required = false)
    private WebServerApplicationContext webServerContext;
    @Autowired(required = false)
    private Environment environment;

    @Autowired
    public ExternalRootExecutor(@Autowired(required = false) AcpClient acpClient,
                                SessionExecutionRegistry sessionExecutionRegistry,
                                ExecutionCheckpointService executionCheckpointService,
                                ChatTurnService chatTurnService,
                                ConversationTranscriptService transcriptService,
                                AgentEventListener agentEventListener,
                                RuntimeEventPublisher runtimeEventPublisher,
                                ExternalTurnLifecycle turnLifecycle) {
        this.acpClient = acpClient;
        this.sessionExecutionRegistry = sessionExecutionRegistry;
        this.executionCheckpointService = executionCheckpointService;
        this.chatTurnService = chatTurnService;
        this.transcriptService = transcriptService;
        this.agentEventListener = agentEventListener;
        this.runtimeEventPublisher = runtimeEventPublisher;
        this.turnLifecycle = turnLifecycle;
    }

    @Override
    public Set<AgentKind> supportedKinds() {
        return SUPPORTED;
    }

    /** 受理事务内登记外部根执行行（CREATED），确保轮次、用户消息与执行行同事务提交。 */
    @Override
    public RuntimeContext admitExecution(RuntimeContext context) {
        ExecutionContext ec = context.executionContext();
        long executionId = requireNumericExecutionId(ec.executionId());
        executionCheckpointService.save(executionId, ec.sessionId(),
                ExecutionStatusCodes.CREATED, null, Instant.now(), null, null);
        return context;
    }

    @Override
    public RootExecutionOutcome execute(RuntimeContext context) {
        return RootExecutionOutcome.ofTerminalState(run(context));
    }

    @Override
    public boolean shouldWakeupPendingInput(RuntimeContext context) {
        if (context == null) {
            return false;
        }
        return context.isExternalTeamCommander()
                || (context.isExternal() && context.teamId() == null && subAgentModeEnabled());
    }

    @Override
    public void cancelRoot(long rootSessionId) {
        if (acpClient == null) {
            return;
        }
        try {
            acpClient.cancelSession(rootSessionId);
        } catch (RuntimeException e) {
            log.debug("取消外部 ACP 会话失败: rootSessionId={}, error={}", rootSessionId, e.toString());
        }
    }

    /** 执行一轮外部 ACP 根会话对话并返回终态。 */
    public ExecutionState run(RuntimeContext context) {
        ExecutionContext ec = context.executionContext();
        long sessionId = ec.sessionId();
        long rootSessionId = ec.rootSessionId();
        String executionIdStr = ec.executionId();
        long executionId = requireNumericExecutionId(executionIdStr);
        Long turnId = context.turnId();
        AcpPeer peer = context.externalPeer();
        long historyRevision = context.session() != null && context.session().getHistoryRevision() != null
                ? context.session().getHistoryRevision() : 1L;

        Map<String, Object> eventMeta = ExecutionEventMetadata.of(
                rootSessionId, sessionId, turnId, null, historyRevision);
        ExternalTurnLifecycle.TurnHandle handle = new ExternalTurnLifecycle.TurnHandle(
                rootSessionId, sessionId, executionId, executionIdStr);
        handle.attachTurnId(turnId);
        handle.attachEventMeta(eventMeta);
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
            chatTurnService.markRunning(executionIdStr, startedAt, rootSessionId);

            agentEventListener.onExecutionStart(new ExecutionStartEvent(executionIdStr, eventMeta));
            turnLifecycle.broadcastQuietly(turnId);

            turnRecorder = ExternalTurnRecorder.builder()
                    .runtimeEvents(runtimeEventPublisher)
                    .streamListener(agentEventListener)
                    .transcriptService(transcriptService)
                    .scope(new ExternalTurnRecorder.TurnScope(
                            rootSessionId, sessionId, executionId, executionIdStr,
                            turnId, peer.getPeerKey(), eventMeta))
                    .build();
            AcpClient.SessionUpdateListener streamListener = turnLifecycle.createStreamListener(
                    handle, turnRecorder,
                    () -> !sessionExecutionRegistry.isAdmissionStopped(rootSessionId, executionIdStr));

            String promptText = extractPromptText(context);
            // 人工发起的新轮对话清零外部自动续跑计数，让用户始终能走回正常交互。
            if (!promptText.startsWith(PendingInputTexts.CONTINUATION_HEADER)) {
                externalAutoRounds.reset(rootSessionId);
            }
            AcpClient.PromptCommand promptCommand = new AcpClient.PromptCommand(
                    rootSessionId, sessionId, executionId, turnId,
                    peer, ec.cwd(), promptText, extractPromptImages(context), streamListener);
            AcpClient.SessionBootstrap bootstrap = buildCollaborationBootstrap(context, historyRevision);
            AcpClient.PromptOutcome outcome = bootstrap == AcpClient.SessionBootstrap.NONE
                    ? acpClient.prompt(promptCommand)
                    : acpClient.prompt(promptCommand, bootstrap);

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
                turnLifecycle.finishQuietly(turnRecorder, executionIdStr);
            }

            turnLifecycle.settleTerminal(handle, terminalState, errorMessage);
            return terminalState;
        } catch (RuntimeException e) {
            boolean cancelled = sessionExecutionRegistry.isAdmissionStopped(rootSessionId, executionIdStr);
            log.warn("外部 ACP 根执行{}: sessionId={}, executionId={}, error={}",
                    cancelled ? "已取消" : "失败", sessionId, executionIdStr, e.toString());
            turnLifecycle.finishQuietly(turnRecorder, executionIdStr);
            if (cancelled) {
                turnLifecycle.settleTerminal(handle, ExecutionState.CANCELLED, null);
                return ExecutionState.CANCELLED;
            }
            String errorMessage = e.getMessage() != null && !e.getMessage().isBlank() ? e.getMessage() : e.toString();
            turnLifecycle.settleTerminal(handle, ExecutionState.FAILED, errorMessage);
            return ExecutionState.FAILED;
        } catch (Error error) {
            log.error("外部 ACP 根执行发生严重错误: sessionId={}, executionId={}", sessionId, executionIdStr, error);
            turnLifecycle.finishQuietly(turnRecorder, executionIdStr);
            turnLifecycle.settleTerminal(handle, ExecutionState.FAILED, error.toString());
            throw error;
        }
    }

    private static long requireNumericExecutionId(String executionIdStr) {
        Long executionId = ExecutionIdentity.numericOrNull(executionIdStr);
        if (executionId == null) {
            throw new IllegalStateException("外部根执行缺少数字 executionId: " + executionIdStr);
        }
        return executionId;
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

    private AcpClient.SessionBootstrap buildCollaborationBootstrap(RuntimeContext context, long historyRevision) {
        if (context.teamId() != null) {
            return buildTeamCommanderBootstrap(context, historyRevision);
        }
        return buildGeneralDelegationBootstrap(context, historyRevision);
    }

    private AcpClient.SessionBootstrap buildTeamCommanderBootstrap(RuntimeContext context, long historyRevision) {
        ExecutionContext ec = context.executionContext();
        long rootSessionId = ec.rootSessionId();
        Long teamId = context.teamId();
        Long commanderAgentId = context.agentId();
        if (teamId == null || commanderAgentId == null || teamMcpRegistry == null || teamService == null) {
            return AcpClient.SessionBootstrap.NONE;
        }
        TeamVO team = teamService.findById(teamId).getData();
        if (team == null) {
            return AcpClient.SessionBootstrap.NONE;
        }
        AgentPermissionMode mode = ec.permissionMode() != null
                ? ec.permissionMode()
                : AgentPermissionMode.DELEGATED_APPROVAL;
        String token = teamMcpRegistry.registerOrUpdate(new ExternalTeamMcpRegistry.TeamMcpBinding(
                rootSessionId, teamId, commanderAgentId, ec.executionId(), context.turnId(), ec.cwd(), mode,
                historyRevision, CollaborationScope.TEAM_COMMANDER));
        String mcpUrl = "http://127.0.0.1:" + resolveServerPort() + ExternalTeamMcpRegistry.ENDPOINT_PATH;
        AcpClient.McpServerSpec server = new AcpClient.McpServerSpec(
                "lingxi-team", mcpUrl, Map.of("Authorization", "Bearer " + token));
        String teamDesc = team.getDescription() != null && !team.getDescription().isBlank()
                ? team.getDescription() : team.getName();
        String rosterPrefix = TeamPromptComposer.commanderPrompt(
                "You are operating as a LingXi team commander with MCP tools (`call_sub_agent`, `send_mail_to_agent`, `peek_teammate_state`, `terminate_sub_agent`) exposed by the `lingxi-team` MCP server.",
                TeamPromptComposer.TeamContext.commander(team.getAgents(), commanderAgentId, rootSessionId, teamDesc));
        return new AcpClient.SessionBootstrap(List.of(server), rosterPrefix);
    }

    private AcpClient.SessionBootstrap buildGeneralDelegationBootstrap(RuntimeContext context, long historyRevision) {
        ExecutionContext ec = context.executionContext();
        long rootSessionId = ec.rootSessionId();
        Long executorAgentId = context.agentId();
        AcpPeer peer = context.externalPeer();
        if (teamMcpRegistry == null || agentService == null || executorAgentId == null
                || peer == null || !subAgentModeEnabled() || !supportsMcpHttp(peer.getPeerKey())) {
            revokeMcpSessionQuietly(rootSessionId);
            return AcpClient.SessionBootstrap.NONE;
        }
        List<AgentVO> targets = delegatableTargetsExcluding(executorAgentId);
        if (targets.isEmpty()) {
            revokeMcpSessionQuietly(rootSessionId);
            return AcpClient.SessionBootstrap.NONE;
        }
        AgentPermissionMode mode = ec.permissionMode() != null
                ? ec.permissionMode()
                : AgentPermissionMode.DELEGATED_APPROVAL;
        String token = teamMcpRegistry.registerOrUpdate(new ExternalTeamMcpRegistry.TeamMcpBinding(
                rootSessionId, null, executorAgentId, ec.executionId(), context.turnId(), ec.cwd(), mode,
                historyRevision, CollaborationScope.GENERAL_DELEGATION));
        String mcpUrl = "http://127.0.0.1:" + resolveServerPort() + ExternalTeamMcpRegistry.ENDPOINT_PATH;
        AcpClient.McpServerSpec server = new AcpClient.McpServerSpec(
                "lingxi-collab", mcpUrl, Map.of("Authorization", "Bearer " + token));
        String rosterPrefix = TeamPromptComposer.soloPrompt(
                "You are operating as a LingXi agent with delegation MCP tools (`call_sub_agent`, `terminate_sub_agent`) exposed by the `lingxi-collab` MCP server.",
                targets);
        return new AcpClient.SessionBootstrap(List.of(server), rosterPrefix);
    }

    private void revokeMcpSessionQuietly(long rootSessionId) {
        if (teamMcpRegistry != null) {
            teamMcpRegistry.revokeSession(rootSessionId);
        }
    }

    private boolean subAgentModeEnabled() {
        return settingsProvider != null && settingsProvider.current()
                .map(SettingsView::subAgentMode)
                .orElse(false);
    }

    private boolean supportsMcpHttp(String peerKey) {
        return acpPeerRegistryService != null && acpPeerRegistryService.supportsMcpHttp(peerKey);
    }

    private List<AgentVO> delegatableTargetsExcluding(long selfAgentId) {
        List<AgentVO> all = agentService.listDelegatable().getData();
        if (all == null || all.isEmpty()) {
            return List.of();
        }
        return all.stream()
                .filter(agent -> agent != null && !Long.valueOf(selfAgentId).equals(agent.getId()))
                .toList();
    }

    private int resolveServerPort() {
        WebServer server = webServerContext == null ? null : webServerContext.getWebServer();
        if (server != null && server.getPort() > 0) {
            return server.getPort();
        }
        if (environment != null) {
            Integer localPort = environment.getProperty("local.server.port", Integer.class);
            if (localPort != null && localPort > 0) {
                return localPort;
            }
            Integer configured = environment.getProperty("server.port", Integer.class);
            if (configured != null && configured > 0) {
                return configured;
            }
        }
        return 8088;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
