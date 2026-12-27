package com.summit.lx.workflow.infrastructure.tools.sub_agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.anno.Tool;
import com.summit.core.anno.type.*;
import com.summit.core.tool.ConcurrentPolicy;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.core.tool.ToolExecutor;
import com.summit.lx.acp.application.AcpPeerRegistryService;
import com.summit.lx.agent.application.service.AgentService;
import com.summit.lx.agent.application.vo.AgentVO;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.model.AgentPermissionMode;
import com.summit.lx.team.application.service.TeamService;
import com.summit.lx.team.application.vo.TeamVO;
import com.summit.lx.tools.application.port.ToolCatalog;
import com.summit.lx.workflow.application.acp.ExternalAcpPromptComposer;
import com.summit.lx.workflow.application.runtime.ExternalSubAgentDelegationStrategy;
import com.summit.lx.workflow.application.runtime.LocalSubAgentDelegationStrategy;
import com.summit.lx.workflow.application.runtime.SubAgentDelegationRouter;
import com.summit.lx.workflow.application.runtime.SubAgentDelegationStrategy;
import com.summit.lx.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import com.summit.lx.workflow.infrastructure.tools.arguments.CallSubAgentToolArgument;
import com.summit.lx.workflow.infrastructure.tools.arguments.ToolArgumentReader;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.delegation.AsyncDelegationSubmitter;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.delegation.ExternalAsyncDelegationSubmitter;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.delegation.SubAgentRequestFactory;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.result.AsyncDelegationResultRenderer;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.session.SubSessionResolver;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 统一子代理委派入口：把独立任务异步委派给指定的团队成员或可委派子代理。
 *
 * <p>本类只负责参数解析、目标资格校验、工作目录解析与按 {@code AgentKind} 路由分发，
 * 不感知本地 Harness、外部 ACP 或未来其他智能体类别的委派细节。</p>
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
                type = ValueType.STRING,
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

    private final AgentService agentService;
    private final TeamService teamService;
    private final SubAgentToolScope toolScope;
    private final SubAgentDelegationRouter delegationRouter;

    /** 生产构造器：面向策略路由器编排，不依赖具体智能体委派实现。 */
    @Autowired
    public CallSubAgentTool(AgentService agentService,
                            TeamService teamService,
                            SubAgentToolScope toolScope,
                            SubAgentDelegationRouter delegationRouter) {
        this.agentService = agentService;
        this.teamService = teamService;
        this.toolScope = toolScope;
        this.delegationRouter = delegationRouter;
    }

    /** 存量单测兼容构造（含外部 ACP 依赖）：自动装配本地与外部策略路由器。 */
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
        this(agentService, teamService, toolScope, new SubAgentDelegationRouter(List.of(
                new LocalSubAgentDelegationStrategy(subSessionResolver, sessionExecutionRegistry, toolScope,
                        asyncResultRenderer, requestFactory, asyncDelegationSubmitter),
                new ExternalSubAgentDelegationStrategy(subSessionResolver, sessionExecutionRegistry, toolScope,
                        asyncResultRenderer, acpPeerRegistryService, externalAsyncDelegationSubmitter, null,
                        new ExternalAcpPromptComposer()))));
    }

    /** 存量单测兼容构造（仅本地委派依赖）。 */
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

            SubAgentDelegationStrategy strategy = delegationRouter.require(agent.effectiveKind());
            if (toolScope.callerPermissionMode(toolExecution) == AgentPermissionMode.READ_ONLY_REVIEW) {
                ToolExecuteResult readOnlyError = strategy.validateReadOnlyDelegation(agent);
                if (readOnlyError != null) {
                    return readOnlyError;
                }
            }

            String workDir = resolveWorkDir(argument.getWorkDir(), toolExecution);
            return strategy.delegate(new SubAgentDelegationStrategy.SubAgentDelegationContext(
                    toolExecution, argument, agent, team, workDir));
        } catch (ClientException e) {
            return ToolExecuteResult.err(e.getMessage());
        } catch (Exception e) {
            return ToolExecuteResult.err("Tool execution error: " + e);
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
