package com.summit.lx.workflow.application.chat;

import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.Execution;
import com.summit.lx.agent.application.service.AgentService;
import com.summit.lx.agent.application.vo.AgentVO;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.team.application.service.TeamService;
import com.summit.lx.team.application.vo.TeamVO;
import com.summit.lx.user_configs.application.service.SettingsProvider;
import com.summit.lx.user_configs.application.vo.SettingsView;
import com.summit.lx.workflow.application.acp.ExternalCollaborationBootstrapFactory;
import com.summit.lx.workflow.infrastructure.harness.agent.SubAgent;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;

/**
 * 执行编排器：Agent 绑定与模型回落已在 RequestPreparer.prepare 内完成（HC-1/HC-2 的身份前置），
 * 这里只负责「选人设与工具清单 → 构造 AgentRequest → 登记或运行」。
 *
 * <p>会话永远有一个 Agent 在执行（团队指挥者 / 会话执行体 / 未指定即内置默认智能体），
 * 因此创建与执行都只走 {@link SubAgent}。</p>
 */
@Component
@RequiredArgsConstructor
public class AgentWorkflowOrchestratorImpl implements AgentWorkflowOrchestrator {

    private final SubAgent subAgent;
    private final TeamService teamService;
    private final RequestPreparer requestPreparer;
    private final AgentService agentService;
    /** 全局委派开关的唯一读取点：与团队绑定正交，只影响非团队会话。 */
    private final SettingsProvider settingsProvider;

    /** 受理阶段：只登记不运行。 */
    @Override
    public Execution createExecution(RuntimeContext context) {
        return subAgent.createExecution(buildRequest(context));
    }

    /** 执行阶段：只分发。 */
    @Override
    public Execution execute(RuntimeContext context, Execution execution) {
        return subAgent.execute(execution);
    }

    /**
     * 按身份解析人设与工具清单，构造本次执行请求。
     *
     * <p>两档差异全部集中在这里：团队取指挥者人设并补协作工具；单 Agent（含内置默认智能体）
     * 用会话绑定的那条 Agent 记录，工具清单也只认它自己的配置。</p>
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

            return requestPreparer.buildRequest(new RequestPreparer.ExecutorProfile(
                    commander.getName(),
                    TeamPromptComposer.commanderPrompt(
                            Objects.toString(commander.getPrompt(), ""),
                            TeamPromptComposer.TeamContext.commander(
                                    team.getAgents(), commanderAgentId, context.session().getId(), team.getDescription())
                    ),
                    commander.getToolList(),
                    commander.getRequireSkills(),
                    commander.isBuiltinDefault(),
                    commander.getMaxSteps()
            ), context);
        }
        // 未指定执行体在 RequestPreparer#resolveBinding 就落成了内置默认智能体，不会为空。
        AgentVO executor = agentService.findById(context.agentId()).getData();
        if (executor == null) throw new ClientException("未找到指定的 Agent: " + context.agentId());
        return requestPreparer.buildRequest(new RequestPreparer.ExecutorProfile(
                executor.getName(), executorPrompt(executor), executor.getToolList(), executor.getRequireSkills(),
                executor.isBuiltinDefault(), executor.getMaxSteps()
        ), context);
    }

    /**
     * 单 Agent 会话的人设：开委派时换成「通用委派」话术，否则原样用它自己的提示词。
     *
     * <p>不复用团队话术：团队成员名单、主理人身份与邮件协调在非团队会话里一件都不成立，
     * 照搬会让模型去发信给不存在的队友、或者自称主理人。</p>
     */
    private String executorPrompt(AgentVO executor) {
        return subAgentModeEnabled()
                ? TeamPromptComposer.soloPrompt(executor.getPrompt(), delegatableTargets(executor.getId()))
                : executor.getPrompt();
    }

    /** 全局委派开关：设置行未配置时按关闭处理，与 {@code UserConfig#DEFAULT_SUB_AGENT_MODE} 同源。 */
    private boolean subAgentModeEnabled() {
        return settingsProvider.current().map(SettingsView::subAgentMode).orElse(false);
    }

    /** 可委派目录：只列被标记为通用的 Agent 且排除自身，与外部单聊委派共用同一过滤口径。 */
    private List<AgentVO> delegatableTargets(Long selfAgentId) {
        return ExternalCollaborationBootstrapFactory.filterDelegatableTargets(
                agentService.listDelegatable().getData(), selfAgentId);
    }

}
