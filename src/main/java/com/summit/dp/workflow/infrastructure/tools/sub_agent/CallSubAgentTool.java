package com.summit.dp.workflow.infrastructure.tools.sub_agent;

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
import com.summit.dp.agent.application.service.AgentService;
import com.summit.dp.agent.application.vo.AgentVO;
import com.summit.dp.execution.ExecutionAttributes;
import com.summit.dp.team.application.service.TeamService;
import com.summit.dp.team.application.vo.TeamVO;
import com.summit.dp.tools.application.port.ToolCatalog;
import com.summit.dp.workflow.application.acp.AcpClient;
import com.summit.dp.workflow.application.acp.ExternalAgentDelegationService;
import com.summit.dp.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import com.summit.dp.workflow.infrastructure.tools.arguments.CallSubAgentToolArgument;
import com.summit.dp.workflow.infrastructure.tools.arguments.ToolArgumentReader;
import com.summit.dp.workflow.infrastructure.tools.sub_agent.delegation.AsyncDelegationSubmitter;
import com.summit.dp.workflow.infrastructure.tools.sub_agent.delegation.AsyncDelegationTask;
import com.summit.dp.workflow.infrastructure.tools.sub_agent.delegation.SubAgentRequestFactory;
import com.summit.dp.workflow.infrastructure.tools.sub_agent.result.AsyncDelegationResultRenderer;
import com.summit.dp.workflow.infrastructure.tools.sub_agent.session.SubSessionResolver;
import com.summit.dp.workflow.infrastructure.tools.sub_agent.session.SubSessionTarget;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 委派工具：统一承载「本地子 Agent 协作式异步委派（{@code agentId}）」与
 * 「已启用外部标准 ACP Agent 委派（{@code peerKey}）」，两个目标字段互斥。
 *
 * <p>本地分支的目标来源有且只有两种，互斥且各有权威：<b>团队会话</b>取团队名单（团队成员不必标记通用）；
 * <b>非团队会话</b>取通用子代理池（{@code agent.delegatable = true}）。判定收在
 * {@link SubAgentToolScope#validateDelegationTarget} 一处，本类不再写第二份。</p>
 *
 * <p>外部 ACP 分支经 {@link ExternalAgentDelegationService} 通过标准 ACP（stdio）按需拉起外部子进程，
 * 并在同主会话内复用子进程与远端会话上下文，结果直接落主会话工具消息。</p>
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
        Delegate one well-scoped task to a configured teammate or an enabled external ACP agent.
        For local teammates, pass agentId: the delegation is accepted immediately and runs asynchronously so you keep working on the rest of the round. Verify workspace artifacts and validation records yourself; email (send_mail_to_agent) is supplementary and is not the basis for acceptance.
        Require a changed-file list, actual validation commands and results, and unresolved items. If delivery is empty or unclear, inspect files and run checks yourself; if there is no usable output or the teammate fails, complete the work or re-delegate with this explicit format. Handle these internal failures yourself.
        Of course, you can terminate this turn, and you will be notified(the notification will be put into your context as the system message) when the teammate completed his task.
        For enabled external ACP agents, pass peerKey instead of agentId (mutually exclusive); repeated calls to the same peerKey in this session reuse the external subprocess and remote session context.
        """,
    parameters = @ObjectValue(
        properties = {
            @ToolProperty(key = "agentId", value = @Value(
                type = ValueType.INTEGER,
                description = "Local agent id from the commander's teammate list (mutually exclusive with peerKey).")),
            @ToolProperty(key = "peerKey", value = @Value(
                type = ValueType.STRING,
                description = "Enabled external ACP agent peerKey (mutually exclusive with agentId).")),
            @ToolProperty(key = "task", value = @Value(
                type = ValueType.STRING,
                description = "A concrete, self-contained task for the teammate or external agent.")),
            @ToolProperty(key = "prompt", value = @Value(
                type = ValueType.STRING,
                description = "Relevant context, constraints and expected output format.")),
            @ToolProperty(key = "workDir", value = @Value(
                type = ValueType.STRING,
                description = "Current workspace directory.")),
            @ToolProperty(key = "agentName", value = @Value(
                type = ValueType.STRING,
                description = "The name of the target agent."))
        },
        required = {"task"},
        additionalProperties = OptionalBoolean.FALSE),
    concurrentPolicy = ConcurrentPolicy.CONCURRENT,
    hasSideEffects = true,
    maxOutput = 20_000,
    timeout = AcpClient.STREAM_TIMEOUT_MILLIS + 60_000L)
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
    /** 外部 ACP 委派服务（可为 null，仅在传入 peerKey 时使用）。 */
    private final ExternalAgentDelegationService externalDelegationService;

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
                            ExternalAgentDelegationService externalDelegationService) {
        this.objectMapper = objectMapper;
        this.agentService = agentService;
        this.teamService = teamService;
        this.requestFactory = requestFactory;
        this.subSessionResolver = subSessionResolver;
        this.sessionExecutionRegistry = sessionExecutionRegistry;
        this.toolScope = toolScope;
        this.asyncDelegationSubmitter = asyncDelegationSubmitter;
        this.asyncResultRenderer = asyncResultRenderer;
        this.externalDelegationService = externalDelegationService;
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
                sessionExecutionRegistry, toolScope, asyncDelegationSubmitter, asyncResultRenderer, null);
    }

    @Override
    public @NonNull ToolExecuteResult execute(ToolExecution toolExecution) {
        try {
            String args = toolExecution.getArgs();
            if (args == null || args.isBlank()) {
                return ToolExecuteResult.err("工具参数需要非空");
            }
            CallSubAgentToolArgument argument = ToolArgumentReader.read(args, CallSubAgentToolArgument.class);
            if (argument.getTask() == null || argument.getTask().isBlank()) {
                return ToolExecuteResult.err("未说明需要委派的具体任务");
            }
            boolean hasPeerKey = argument.getPeerKey() != null && !argument.getPeerKey().isBlank();
            boolean hasAgentId = argument.getAgentId() != null;
            if (hasPeerKey && hasAgentId) {
                return ToolExecuteResult.err("agentId 与 peerKey 不能同时指定，请二选一");
            }
            if (!hasPeerKey && !hasAgentId) {
                return ToolExecuteResult.err("未说明唤醒的Agent角色信息");
            }
            String workDir = resolveWorkDir(argument.getWorkDir(), toolExecution);
            if (hasPeerKey) {
                return delegateExternal(toolExecution, argument, workDir);
            }
            return delegateLocal(toolExecution, argument, workDir);
        } catch (Exception e) {
            return ToolExecuteResult.err("工具执行遇到错误:" + e);
        }
    }

    private ToolExecuteResult delegateExternal(ToolExecution toolExecution,
                                               CallSubAgentToolArgument argument,
                                               String workDir) {
        if (externalDelegationService == null) {
            return ToolExecuteResult.err("外部 ACP 委派能力未启用");
        }
        Long rootSessionId = toolScope.resolveRootSessionId(toolExecution);
        Long executionId = ExecutionAttributes.workflowExecutionId(
                toolExecution.getAttributes(), toolExecution.getExecutionId());
        ExternalAgentDelegationService.DelegationResult result = externalDelegationService.delegate(
                new ExternalAgentDelegationService.DelegationCommand(
                        rootSessionId, executionId, null, argument.getPeerKey(),
                        argument.getTask(), argument.getPrompt(), workDir));
        return result.success()
                ? ToolExecuteResult.success(result.payload())
                : ToolExecuteResult.err(result.payload());
    }

    /** 本地子 Agent 入口编排：把模型参数校验成「可执行的委派」，任何一步不成立都在这里就地收口。 */
    private ToolExecuteResult delegateLocal(ToolExecution toolExecution, CallSubAgentToolArgument argument,
                                            String workDir) throws JsonProcessingException {
        Long agentId = argument.getAgentId();
        AgentVO agent = agentService.findById(agentId).getData();
        if (agent == null) {
            return ToolExecuteResult.err("未找到指定的Agent: " + agentId);
        }

        // 团队模式的目标来源是团队名单，非团队模式是「通用子代理池」：两条来源互斥，
        // 判定收在 {@link SubAgentToolScope#validateDelegationTarget} 一处，不在本类再写一份。
        Long teamId = toolScope.resolveTeamId(toolExecution);
        TeamVO team = null;
        if (teamId != null) {
            team = teamService.findById(teamId).getData();
            if (team == null) {
                return ToolExecuteResult.err("未找到指定的团队: " + teamId);
            }
        }
        ToolExecuteResult targetError = toolScope.validateDelegationTarget(agent, team, toolExecution);
        if (targetError != null) {
            return targetError;
        }

        return executeChildAsync(toolExecution, argument, agent, team, workDir);
    }

    /**
     * 协作式（异步）委派：只做「解析子会话 → 组装请求 → 提交前登记 → 提交」四步即返回，
     * <b>不跑子 loop</b>。
     */
    private ToolExecuteResult executeChildAsync(ToolExecution toolExecution, CallSubAgentToolArgument argument,
                                                AgentVO agent, TeamVO team, String workDir) {
        Long rootSessionId = toolScope.resolveSessionId(toolExecution);
        String parentCwd = toolScope.resolveParentCwd(rootSessionId);

        SubSessionTarget target = subSessionResolver.resolve(rootSessionId, agent);
        Long numericSubSessionId = target.numericSubSessionId();

        AgentRequest request = requestFactory.build(argument, agent, team, toolExecution, workDir,
                target.subSessionId(), parentCwd, target.priorMessages());
        argument.setSubSessionId(target.subSessionId());

        // 提交前登记「待启动」：把「已受理但尚未开跑」这段窗口也计入「未结束」。
        if (!sessionExecutionRegistry.registerPendingChild(rootSessionId, numericSubSessionId,
                request.getExecutionId(), toolExecution.getExecutionId())) {
            return ToolExecuteResult.err("主会话已停止，取消启动子Agent");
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
            return ToolExecuteResult.err("委派提交失败: " + e.getMessage());
        }
        return asyncResultRenderer.render(target.subSessionId(), agent.getId(), agent.getName());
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
