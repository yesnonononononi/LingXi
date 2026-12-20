package com.summit.dp.workflow.application.chat;

import com.summit.core.agent.Agent;
import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.Execution;
import com.summit.dp.agent.application.service.AgentService;
import com.summit.dp.agent.application.vo.AgentVO;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.team.application.service.TeamService;
import com.summit.dp.team.application.vo.TeamVO;
import com.summit.dp.user_configs.application.service.SettingsProvider;
import com.summit.dp.user_configs.application.vo.SettingsView;
import com.summit.dp.workflow.infrastructure.harness.agent.IChatAgent;
import com.summit.dp.workflow.infrastructure.harness.agent.SubAgent;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;

/**
 * 执行编排器：Agent 绑定与模型回落已在 RequestPreparer.prepare 内完成（HC-1/HC-2 的身份前置），
 * 这里只负责「选人设与工具清单 → 构造 AgentRequest → 登记或运行」。
 */
@Component
@RequiredArgsConstructor
public class AgentWorkflowOrchestratorImpl implements AgentWorkflowOrchestrator {

    private final SubAgent subAgent;
    private final TeamService teamService;
    private final RequestPreparer requestPreparer;
    private final AgentService agentService;
    private final IChatAgent agent;
    /** 全局委派开关的唯一读取点：与团队绑定正交，只影响非团队会话。 */
    private final SettingsProvider settingsProvider;

    /** 受理阶段：只登记不运行。 */
    @Override
    public Execution createExecution(RuntimeContext context) {
        return resolveAgent(context).createExecution(buildRequest(context));
    }

    /** 执行阶段：只分发。 */
    @Override
    public Execution execute(RuntimeContext context, Execution execution) {
        return resolveAgent(context).execute(execution);
    }

    /**
     * 档位 → Agent 实例。团队与单 Agent 走 {@link SubAgent}，裸模型走 {@link IChatAgent}。
     *
     * <p><b>创建与执行必须共用本方法</b>：{@code Execution.agentId} 由创建方的 {@code id()} 写入，
     * 而两个实现的 {@code id()} 不同（子代理为空串、聊天代理为 {@code chatAgent}），
     * 错配会把这个执行登记到另一个归属下。</p>
     */
    private Agent resolveAgent(RuntimeContext context) {
        if (context.teamId() != null || context.agentId() != null) {
            return subAgent;
        }
        return agent;
    }

    /**
     * 按档位解析人设与工具清单，构造本次执行请求。
     *
     * <p>三档差异全部集中在这里：团队取指挥者人设并补协作工具；单 Agent 用它自己的配置；
     * 裸模型没有 Agent 配置，改授基础工具集。</p>
     *
     * <p><b>本方法必须在受理事务内跑</b>：整份请求会进执行快照，事后补人设与工具清单会让
     * 落库的请求与真正执行的请求不一致。</p>
     */
    private AgentRequest buildRequest(RuntimeContext context) {
        if (context.teamId() != null) {
            TeamVO team = teamService.findById(context.teamId()).getData();
            if (team == null) throw new ClientException("未找到指定的团队: " + context.teamId());

            Long commanderAgentId = team.getCommanderAgentId();
            if (commanderAgentId == null) throw new ClientException("团队未指定指挥者 Agent: " + context.teamId());

            AgentVO commander = agentService.findById(commanderAgentId).getData();
            if (commander == null) throw new ClientException("未找到团队指挥者 Agent: " + commanderAgentId);

            return requestPreparer.buildRequest(
                    TeamPromptComposer.commanderPrompt(
                            Objects.toString(commander.getPrompt(), ""),
                            TeamPromptComposer.TeamContext.commander(
                                    team.getAgents(), commanderAgentId, context.session().getId(), team.getDescription())
                    ),
                    context,
                    commander.getToolList()
            );
        }
        if (context.agentId() != null) {
            AgentVO single = agentService.findById(context.agentId()).getData();
            if (single == null) throw new ClientException("未找到指定的 Agent: " + context.agentId());
            return requestPreparer.buildRequest(singleAgentPrompt(single), context, single.getToolList());
        }
        // 用户输入只留在用户消息中，不能提升为系统人设；委派开关打开时补一段可委派目录，
        // 否则裸模型拿得到 call_sub_agent 却不知道能派给谁，只能靠用户消息里的 id 猜。
        return requestPreparer.buildRequest(bareModelDelegationPrompt(), context, null, true);
    }

    /** 裸模型会话的委派话术：没有人设可拼，只补目录与协作规则；开关关闭时保持原样的空人设。 */
    private String bareModelDelegationPrompt() {
        return subAgentModeEnabled() ? TeamPromptComposer.soloPrompt("", delegatableTargets()) : "";
    }

    /**
     * 单 Agent 会话的人设：开委派时换成「通用委派」话术，否则原样用它自己的提示词。
     *
     * <p>不复用团队话术：团队成员名单、主理人身份与邮件协调在非团队会话里一件都不成立，
     * 照搬会让模型去发信给不存在的队友、或者自称主理人。</p>
     */
    private String singleAgentPrompt(AgentVO single) {
        return subAgentModeEnabled()
                ? TeamPromptComposer.soloPrompt(single.getPrompt(), delegatableTargets())
                : single.getPrompt();
    }

    /** 全局委派开关：设置行未配置时按关闭处理，与 {@code UserConfig#DEFAULT_SUB_AGENT_MODE} 同源。 */
    private boolean subAgentModeEnabled() {
        return settingsProvider.current().map(SettingsView::subAgentMode).orElse(false);
    }

    /** 可委派目录：只列被标记为通用的 Agent；委派入口按同一标记做严格校验。 */
    private List<AgentVO> delegatableTargets() {
        return agentService.listDelegatable().getData();
    }

}
