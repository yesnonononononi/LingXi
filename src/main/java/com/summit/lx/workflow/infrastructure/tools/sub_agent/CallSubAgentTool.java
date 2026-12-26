package com.summit.lx.workflow.infrastructure.tools.sub_agent;

import cn.hutool.core.util.IdUtil;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.agent.AgentRequest;
import com.summit.core.anno.Tool;
import com.summit.core.anno.type.*;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.core.tool.ConcurrentPolicy;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.core.tool.ToolExecutor;
import com.summit.lx.acp.domain.AcpPeer;
import com.summit.lx.agent.application.service.AgentService;
import com.summit.lx.agent.application.vo.AgentVO;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.execution.ExecutionEventMetadata;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.model.AgentPermissionMode;
import com.summit.lx.team.application.service.TeamService;
import com.summit.lx.team.application.vo.TeamVO;
import com.summit.lx.tools.application.port.ToolCatalog;
import com.summit.lx.acp.application.AcpPeerRegistryService;
import com.summit.lx.workflow.infrastructure.lifecycle.ExecutionCoordination;
import com.summit.lx.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import com.summit.lx.workflow.infrastructure.tools.arguments.CallSubAgentToolArgument;
import com.summit.lx.workflow.infrastructure.tools.arguments.ToolArgumentReader;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.delegation.AsyncDelegationSubmitter;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.delegation.AsyncDelegationTask;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.delegation.ExternalAsyncDelegationSubmitter;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.delegation.ExternalAsyncDelegationSubmitter.ExternalAsyncDelegationTask;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.delegation.SubAgentRequestFactory;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.result.AsyncDelegationResultRenderer;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.session.SubSessionResolver;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.session.SubSessionTarget;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 委派工具：统一按 {@code agentId} 承载协作式异步委派。
 *
 * <p>目标资格判定收在 {@link SubAgentToolScope#validateDelegationTarget} 一处（团队会话取团队名单、
 * 非团队会话取通用子代理池），通过后按 {@code targetAgent.isExternal()} 内部路由：
 * 本地智能体走 {@link AsyncDelegationSubmitter}，外部 ACP 智能体走
 * {@link ExternalAsyncDelegationSubmitter}，上游与下游子会话均统一使用 {@code agentId}。</p>
 *
 * NOTICE: The delegated task will be injected into the target context as a {@link UserMessageEntity}
 */
@Slf4j
@Component
@Tool(
    id = ToolCatalog.CALL_SUB_AGENT,
    name = ToolCatalog.CALL_SUB_AGENT,
    executor = CallSubAgentTool.class,
    description = """
        Delegate one well-scoped task to a configured teammate or general-purpose sub-agent by agentId (both local and external ACP agents are routed transparently by agentId).
        Delegated agents are accepted immediately and run asynchronously in their own sub-session so you can keep working or end the turn and receive a system completion notification.
        Verify workspace artifacts and validation records yourself; email (send_mail_to_agent) is supplementary and is not the basis for acceptance.
        Require a changed-file list, actual validation commands and results, and unresolved items. If delivery is empty or unclear, inspect files and run checks yourself; if there is no usable output or the delegate fails, complete the work or re-delegate with this explicit format.
        By default a call reuses the target's latest sub-session in this conversation (keeping its history/remote context). Pass newSession=true to start a fresh parallel sub-session for the same target: it carries no prior history and its session name is numbered like "Agent (1)", "Agent (2)". Use newSession=true when the target already has a running sub-session and you need another one.
        """,
    parameters = @ObjectValue(
        properties = {
            @ToolProperty(key = "agentId", value = @Value(
                type = ValueType.INTEGER,
                description = "Target agent id from the teammate list or delegation targets.")),
            @ToolProperty(key = "task", value = @Value(
                type = ValueType.STRING,
                description = "A concrete, self-contained task for the teammate or sub-agent.")),
            @ToolProperty(key = "prompt", value = @Value(
                type = ValueType.STRING,
                description = "Relevant context, constraints and expected output format.")),
            @ToolProperty(key = "workDir", value = @Value(
                type = ValueType.STRING,
                description = "Current workspace directory.")),
            @ToolProperty(key = "agentName", value = @Value(
                type = ValueType.STRING,
                description = "The name of the target agent.")),
            @ToolProperty(key = "newSession", value = @Value(
                type = ValueType.BOOLEAN,
                description = "Start a fresh sub-session instead of reusing the target's latest one (default false). A fresh sub-session carries no prior history and is numbered in its session name."))
        },
        required = {"agentId", "task"},
        additionalProperties = OptionalBoolean.FALSE),
    concurrentPolicy = ConcurrentPolicy.CONCURRENT,
    hasSideEffects = true,
    maxOutput = 20_000,
    timeout = 30_000L)
public class CallSubAgentTool implements ToolExecutor {

    private final ObjectMapper objectMapper;
    private final AgentService agentService;
    private final TeamService teamService;
    private final SubAgentRequestFactory requestFactory;
    private final SubSessionResolver subSessionResolver;
    private final SessionExecutionRegistry sessionExecutionRegistry;
    private final SubAgentToolScope toolScope;
    /** 协作式提交：子执行专用，独立于工具线程。 */
    private final AsyncDelegationSubmitter asyncDelegationSubmitter;
    /** 受理回执渲染：结构化 JSON（英文键，禁含子代理正文）。 */
    private final AsyncDelegationResultRenderer asyncResultRenderer;
    /** 外部 ACP 节点登记册（可为 null，仅在传入 peerKey 时用于准入校验）。 */
    private final AcpPeerRegistryService acpPeerRegistryService;
    /** 外部 ACP 异步协作提交器（可为 null，仅在传入 peerKey 时使用）。 */
    private final ExternalAsyncDelegationSubmitter externalAsyncDelegationSubmitter;

    @Autowired
    public CallSubAgentTool(ObjectMapper objectMapper,
                            AgentService agentService,
                            TeamService teamService,
                            SubAgentRequestFactory requestFactory,
                            SubSessionResolver subSessionResolver,
                            SessionExecutionRegistry sessionExecutionRegistry,
                            SubAgentToolScope toolScope,
                            AsyncDelegationSubmitter asyncDelegationSubmitter,
                            AsyncDelegationResultRenderer asyncResultRenderer,
                            AcpPeerRegistryService acpPeerRegistryService,
                            ExternalAsyncDelegationSubmitter externalAsyncDelegationSubmitter) {
        this.objectMapper = objectMapper;
        this.agentService = agentService;
        this.teamService = teamService;
        this.requestFactory = requestFactory;
        this.subSessionResolver = subSessionResolver;
        this.sessionExecutionRegistry = sessionExecutionRegistry;
        this.toolScope = toolScope;
        this.asyncDelegationSubmitter = asyncDelegationSubmitter;
        this.asyncResultRenderer = asyncResultRenderer;
        this.acpPeerRegistryService = acpPeerRegistryService;
        this.externalAsyncDelegationSubmitter = externalAsyncDelegationSubmitter;
    }

    public CallSubAgentTool(ObjectMapper objectMapper,
                            AgentService agentService,
                            TeamService teamService,
                            SubAgentRequestFactory requestFactory,
                            SubSessionResolver subSessionResolver,
                            SessionExecutionRegistry sessionExecutionRegistry,
                            SubAgentToolScope toolScope,
                            AsyncDelegationSubmitter asyncDelegationSubmitter,
                            AsyncDelegationResultRenderer asyncResultRenderer) {
        this(objectMapper, agentService, teamService, requestFactory, subSessionResolver,
                sessionExecutionRegistry, toolScope, asyncDelegationSubmitter, asyncResultRenderer, null, null);
    }

    @Override
    public @NonNull ToolExecuteResult execute(ToolExecution toolExecution) {
        try {
            String args = toolExecution.getArgs();
            if (args == null || args.isBlank()) {
                return ToolExecuteResult.err("Tool arguments cannot be empty");
            }
            CallSubAgentToolArgument argument = ToolArgumentReader.read(args, CallSubAgentToolArgument.class);
            if (argument.getTask() == null || argument.getTask().isBlank()) {
                return ToolExecuteResult.err("Delegated task description is required");
            }
            Long agentId = argument.getAgentId();
            if (agentId == null) {
                return ToolExecuteResult.err("Target agent (agentId) must be specified");
            }
            AgentVO agent = agentService.findById(agentId).getData();
            if (agent == null) {
                return ToolExecuteResult.err("Specified agent not found: " + agentId);
            }

            Long teamId = toolScope.resolveTeamId(toolExecution);
            TeamVO team = null;
            if (teamId != null) {
                team = teamService.findById(teamId).getData();
                if (team == null) {
                    return ToolExecuteResult.err("Specified team not found: " + teamId);
                }
            }
            ToolExecuteResult targetError = toolScope.validateDelegationTarget(agent, team, toolExecution);
            if (targetError != null) {
                return targetError;
            }

            String workDir = resolveWorkDir(argument.getWorkDir(), toolExecution);
            if (agent.isExternal()) {
                return delegateExternal(toolExecution, argument, agent, workDir);
            }
            return executeChildAsync(toolExecution, argument, agent, team, workDir);
        } catch (ClientException e) {
            return ToolExecuteResult.err(e.getMessage());
        } catch (Exception e) {
            return ToolExecuteResult.err("Tool execution error: " + e);
        }
    }

    private ToolExecuteResult delegateExternal(ToolExecution toolExecution,
                                               CallSubAgentToolArgument argument,
                                               AgentVO agent,
                                               String workDir) {
        if (acpPeerRegistryService == null || externalAsyncDelegationSubmitter == null) {
            return ToolExecuteResult.err("External ACP delegation is not enabled");
        }
        AcpPeer peer;
        try {
            peer = acpPeerRegistryService.requireDelegatable(agent.getExternalPeerKey());
        } catch (ClientException e) {
            return ToolExecuteResult.err(e.getMessage());
        }

        Long rootSessionId = toolScope.resolveRootSessionId(toolExecution);
        if (rootSessionId == null) {
            rootSessionId = toolScope.resolveSessionId(toolExecution);
        }
        String parentCwd = toolScope.resolveParentCwd(rootSessionId);
        boolean newSession = Boolean.TRUE.equals(argument.getNewSession());
        synchronized (ExecutionCoordination.monitor("control:" + rootSessionId)) {
            SubSessionTarget target = subSessionResolver.resolve(rootSessionId, agent, newSession);
            Long numericSubSessionId = target.numericSubSessionId();
            argument.setSubSessionId(target.subSessionId());

            long childExecutionId = IdUtil.getSnowflakeNextId();
            String childExecutionIdStr = String.valueOf(childExecutionId);
            try {
                if (!sessionExecutionRegistry.registerPendingChild(rootSessionId, numericSubSessionId,
                        childExecutionIdStr, toolExecution.getExecutionId())) {
                    return ToolExecuteResult.err("Main session has stopped; cancelled starting external agent");
                }
            } catch (ClientException e) {
                return ToolExecuteResult.err(e.getMessage()
                        + "; this external agent already has a running task; pass newSession=true to start a parallel sub-session");
            }
            // 建行统一走通用子会话 agent_id 链路，下游无感知。
            if (!target.reused()) {
                try {
                    subSessionResolver.createSubSession(numericSubSessionId, rootSessionId, parentCwd, agent,
                            argument.getTask());
                } catch (RuntimeException e) {
                    sessionExecutionRegistry.revokeChild(rootSessionId, numericSubSessionId, childExecutionIdStr);
                    log.warn("外部子会话建行失败: rootSessionId={}, subSessionId={}, agentId={}",
                            rootSessionId, numericSubSessionId, agent.getId(), e);
                    return ToolExecuteResult.err("Failed to create external sub-session: " + e.getMessage());
                }
            }

            Long rootExecutionId = ExecutionAttributes.workflowExecutionId(
                    toolExecution.getAttributes(), toolExecution.getExecutionId());
            Long parentTurnId = ExecutionEventMetadata.turnId(toolExecution.getEventMetaData());
            Long parsedRevision = ExecutionEventMetadata.parseHistoryRevision(toolExecution.getEventMetaData());
            long historyRevision = parsedRevision == null || parsedRevision <= 0L ? 1L : parsedRevision;
            try {
                externalAsyncDelegationSubmitter.submit(new ExternalAsyncDelegationTask(
                        rootSessionId, numericSubSessionId, parentCwd, rootExecutionId,
                        parentTurnId, historyRevision, childExecutionId, agent.getId(), target, peer,
                        argument.getTask(), argument.getPrompt(), workDir));
            } catch (RuntimeException e) {
                log.warn("外部 ACP 委派提交失败，登记撤销由提交方负责: rootSessionId={}, subSessionId={}, agentId={}, executionId={}",
                        rootSessionId, numericSubSessionId, agent.getId(), childExecutionIdStr, e);
                return ToolExecuteResult.err("Failed to submit external delegation: " + e.getMessage());
            }
            return asyncResultRenderer.render(target.subSessionId(), agent.getId(), agent.getName());
        }
    }

    /**
     * 协作式（异步）委派：只做「解析子会话 → 组装请求 → 提交前登记 → 提交」四步即返回，
     * <b>不跑子 loop</b>。
     */
    private ToolExecuteResult executeChildAsync(ToolExecution toolExecution, CallSubAgentToolArgument argument,
                                                AgentVO agent, TeamVO team, String workDir) {
        Long rootSessionId = toolScope.resolveSessionId(toolExecution);
        String parentCwd = toolScope.resolveParentCwd(rootSessionId);
        boolean newSession = Boolean.TRUE.equals(argument.getNewSession());

        // 同一根会话的委派串行化：查重、取号、建行与占槽必须在一把锁里（与 registerPendingChild 同锁），
        // 否则并发两路会分到同一个序号，唯一索引只能把竞态变成一次失败。
        synchronized (ExecutionCoordination.monitor("control:" + rootSessionId)) {
            SubSessionTarget target = subSessionResolver.resolve(rootSessionId, agent, newSession);
            Long numericSubSessionId = target.numericSubSessionId();

            AgentRequest request = requestFactory.build(argument, agent, team, toolExecution, workDir,
                    target.subSessionId(), parentCwd, target.priorMessages());
            argument.setSubSessionId(target.subSessionId());

            // 提交前登记「待启动」：把「已受理但尚未开跑」这段窗口也计入「未结束」。
            try {
                if (!sessionExecutionRegistry.registerPendingChild(rootSessionId, numericSubSessionId,
                        request.getExecutionId(), toolExecution.getExecutionId())) {
                    return ToolExecuteResult.err("Main session has stopped; cancelled starting sub-agent");
                }
            } catch (ClientException e) {
                return ToolExecuteResult.err(e.getMessage()
                        + "; this agent already has a running task; pass newSession=true to start a parallel sub-session");
            }

            // 建行前移到工具内：取消校验已通过、序号可锁内取，失败与撞键都能就地报回模型，
            // 而不是先回执「已受理」再在异步线程追认建不出来。
            if (!target.reused()) {
                try {
                    subSessionResolver.createSubSession(numericSubSessionId, rootSessionId, parentCwd, agent,
                            argument.getTask());
                } catch (RuntimeException e) {
                    sessionExecutionRegistry.revokeChild(rootSessionId, numericSubSessionId, request.getExecutionId());
                    log.warn("子会话建行失败: rootSessionId={}, subSessionId={}, executionId={}",
                            rootSessionId, numericSubSessionId, request.getExecutionId(), e);
                    return ToolExecuteResult.err("Failed to create sub-session: " + e.getMessage());
                }
            }

            Long rootExecutionId = ExecutionAttributes.workflowExecutionId(
                    toolExecution.getAttributes(), toolExecution.getExecutionId());
            try {
                asyncDelegationSubmitter.submit(new AsyncDelegationTask(rootSessionId, numericSubSessionId, parentCwd,
                        rootExecutionId, target, agent, argument, toolExecution, request));
            } catch (RuntimeException e) {
                // 线程池拒绝等提交失败：撤销登记由提交方负责（交接前由提交方兜底、交接后归统一入口），
                // 这里只把失败报回给模型 —— 绝不谎报已委派（否则模型以为已委派而漏做），也不撤第二遍。
                log.warn("委派提交失败，登记撤销由提交方负责: rootSessionId={}, subSessionId={}, executionId={}",
                        rootSessionId, numericSubSessionId, request.getExecutionId(), e);
                return ToolExecuteResult.err("Failed to submit delegation: " + e.getMessage());
            }
            return asyncResultRenderer.render(target.subSessionId(), agent.getId(), agent.getName());
        }
    }

    private String resolveWorkDir(String requestedWorkDir, ToolExecution toolExecution) {
        if (requestedWorkDir != null && !requestedWorkDir.isBlank()) {
            return requestedWorkDir;
        }
        if (toolExecution.getWorkspace() != null && toolExecution.getWorkspace().workDir() != null) {
            return toolExecution.getWorkspace().workDir();
        }
        Long rootSessionId = toolScope.resolveRootSessionId(toolExecution);
        return toolScope.resolveParentCwd(rootSessionId);
    }
}
