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
import com.summit.dp.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import com.summit.dp.workflow.infrastructure.tools.arguments.CallSubAgentToolArgument;
import com.summit.dp.workflow.infrastructure.tools.arguments.ToolArgumentReader;
import com.summit.dp.workflow.infrastructure.tools.sub_agent.delegation.AsyncDelegationSubmitter;
import com.summit.dp.workflow.infrastructure.tools.sub_agent.delegation.AsyncDelegationTask;
import com.summit.dp.workflow.infrastructure.tools.sub_agent.delegation.SubAgentRequestFactory;
import com.summit.dp.workflow.infrastructure.tools.sub_agent.result.AsyncDelegationResultRenderer;
import com.summit.dp.workflow.infrastructure.tools.sub_agent.session.SubSessionResolver;
import com.summit.dp.workflow.infrastructure.tools.sub_agent.session.SubSessionTarget;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 委派工具：把一段任务交给另一个 Agent 并<b>立即受理</b>，让调用者继续推进本轮其它工作。
 *
 * <p>目标来源有且只有两种，互斥且各有权威：<b>团队会话</b>取团队名单（团队成员不必标记通用）；
 * <b>非团队会话</b>取通用子代理池（{@code agent.delegatable = true}）。判定收在
 * {@link SubAgentToolScope#validateDelegationTarget} 一处，本类不再写第二份。</p>
 *
 * <p>本类只做<b>请求线程内的编排</b>：校验参数与目标资格 → 解析目标子会话 → 组装请求 →
 * <b>提交前登记</b>子执行 → 提交异步任务 → 渲染受理回执。真正的建行 / 落账 / 跑子 loop 由
 * {@link AsyncDelegationSubmitter} 在异步线程内独立完成。各块可独立理解的逻辑都落在协作者上：
 * 请求组装见 {@link SubAgentRequestFactory}，复用与建行见 {@link SubSessionResolver}。</p>
 *
 * <p>只有一种运行模式（协作式异步）：委派是「先受理、后核验」——回执只是受理，交付以子代理工作
 * 目录里的实际产物与验证记录为准。编排顺序里有两处不能调换：<b>组装请求必须早于登记</b>
 * （组装失败即返回错误，不产生任何登记残留）；<b>登记必须早于提交</b>（提交失败要能撤销登记，
 * 不留孤儿）。</p>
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
        Delegate one well-scoped task to a configured teammate.
        The delegation is accepted immediately; the teammate runs asynchronously so you keep working on the rest of the round. Verify workspace artifacts and validation records yourself; email (send_mail_to_agent) is supplementary and is not the basis for acceptance.
        Require a changed-file list, actual validation commands and results, and unresolved items. If delivery is empty or unclear, inspect files and run checks yourself; if there is no usable output or the teammate fails, complete the work or re-delegate with this explicit format. Handle these internal failures yourself.
        Of course, you can terminate this turn, and you will be notified(the notification will be put into your context as the system message) when the teammate completed his task
        """,
    parameters = @ObjectValue(
        properties = {
            @ToolProperty(key = "agentId", value = @Value(
                type = ValueType.INTEGER,
                description = "Agent id from the commander's teammate list.")),
            @ToolProperty(key = "task", value = @Value(
                type = ValueType.STRING,
                description = "A concrete, self-contained task for the teammate.")),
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
        required = {"agentId", "task"},
        additionalProperties = OptionalBoolean.FALSE),
    concurrentPolicy = ConcurrentPolicy.CONCURRENT,
    hasSideEffects = true,
    maxOutput = 20_000,
    timeout = 36_000L)
public class CallSubAgentTool extends AbstractAgentDelegationTool<CallSubAgentToolArgument> {

    private final ObjectMapper objectMapper;
    private final AgentService agentService;
    private final TeamService teamService;
    private final SubAgentRequestFactory requestFactory;
    private final SubSessionResolver subSessionResolver;
    private final SessionExecutionRegistry sessionExecutionRegistry;
    /** 协作式提交：子执行专用，独立于工具线程。 */
    private final AsyncDelegationSubmitter asyncDelegationSubmitter;
    /** 受理回执渲染：结构化 JSON（英文键，禁含子代理正文）。 */
    private final AsyncDelegationResultRenderer asyncResultRenderer;

    public CallSubAgentTool(ObjectMapper objectMapper,
                            AgentService agentService,
                            TeamService teamService,
                            SubAgentRequestFactory requestFactory,
                            SubSessionResolver subSessionResolver,
                            SessionExecutionRegistry sessionExecutionRegistry,
                            SubAgentToolScope toolScope,
                            AsyncDelegationSubmitter asyncDelegationSubmitter,
                            AsyncDelegationResultRenderer asyncResultRenderer) {
        super(toolScope);
        this.objectMapper = objectMapper;
        this.agentService = agentService;
        this.teamService = teamService;
        this.requestFactory = requestFactory;
        this.subSessionResolver = subSessionResolver;
        this.sessionExecutionRegistry = sessionExecutionRegistry;
        this.asyncDelegationSubmitter = asyncDelegationSubmitter;
        this.asyncResultRenderer = asyncResultRenderer;
    }

    @Override
    protected Class<CallSubAgentToolArgument> argumentType() {
        return CallSubAgentToolArgument.class;
    }

    @Override
    protected String extractTask(CallSubAgentToolArgument argument) {
        return argument.getTask();
    }

    @Override
    protected String extractWorkDir(CallSubAgentToolArgument argument) {
        return argument.getWorkDir();
    }

    @Override
    protected ToolExecuteResult validateTargetArgument(CallSubAgentToolArgument argument) {
        if (argument.getAgentId() == null) {
            return ToolExecuteResult.err("未说明唤醒的Agent角色信息");
        }
        return null;
    }

    /** 入口编排：把模型参数校验成「可执行的委派」，任何一步不成立都在这里就地收口。 */
    @Override
    protected ToolExecuteResult doDelegate(ToolExecution toolExecution, CallSubAgentToolArgument argument,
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
     *
     * <p>请求组装与登记都在<b>请求线程内</b>完成（只读解析，可失败即返回错误）：组装失败时尚无登记，
     * 不产生任何痕迹；登记成功而提交失败（线程池拒绝）时由提交方撤销登记（归属划分见
     * {@code AsyncDelegationSubmitter#submit}），本类只把失败报回给模型，绝不留下永不结束的幽灵条目，
     * 也不重复撤销一次。
     * 返回结构化 JSON，让指挥者立即拿回控制权继续本轮其它工作。</p>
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



}
