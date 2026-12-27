package com.summit.lx.workflow.application.acp;

import com.summit.lx.acp.application.AcpPeerRegistryService;
import com.summit.lx.acp.application.port.AcpClient;
import com.summit.lx.acp.domain.AcpPeer;
import com.summit.lx.agent.application.service.AgentService;
import com.summit.lx.agent.application.vo.AgentVO;
import com.summit.lx.shared.model.AgentPermissionMode;
import com.summit.lx.team.application.service.TeamService;
import com.summit.lx.team.application.vo.TeamVO;
import com.summit.lx.workflow.application.acp.ExternalTeamMcpRegistry.TeamMcpBinding;
import com.summit.lx.workflow.application.chat.ExecutionContext;
import com.summit.lx.workflow.application.chat.RuntimeContext;
import com.summit.lx.workflow.application.chat.TeamPromptComposer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 外部 ACP 协作根会话的回调 MCP 引导装配与首轮提示词前缀：团队指挥者与单聊通用委派共用
 * 同一个协作 MCP 服务与同一个 {@link AcpClient.SessionBootstrap}。
 *
 * <p>协作 MCP 注入与首轮提示词是两件事：MCP 由准入门禁（判据统一在 {@link ExternalCollaborationPolicy}）
 * 决定，门禁不过就不注入、并撤销旧令牌；首轮前缀（渲染语法 + 执行者人设职责）只要执行者能解析到就下发，
 * 与能不能委派无关。</p>
 */
@Slf4j
@Component
public class ExternalCollaborationBootstrapFactory {

    /** 回调 MCP Server 名：团队指挥者与外部单聊通用委派合并为同一个协作服务。 */
    private static final String COLLAB_MCP_SERVER_NAME = "lingxi-collab";

    /** 链路说明：跟执行者人设一起告诉外部模型，这几个协作工具来自本地回调的 MCP Server。 */
    private static final String COMMANDER_LEAD_IN = "You are operating as a LingXi team commander with MCP tools "
            + "(`call_sub_agent`, `send_mail_to_agent`, `peek_teammate_state`, `terminate_sub_agent`) "
            + "exposed by the `lingxi-collab` MCP server.";
    private static final String DELEGATION_LEAD_IN = "You are operating as a LingXi agent with delegation MCP tools "
            + "(`call_sub_agent`, `send_mail_to_agent`, `peek_teammate_state`, `terminate_sub_agent`) "
            + "exposed by the `lingxi-collab` MCP server.";

    private final TeamService teamService;
    private final AgentService agentService;
    private final AcpPeerRegistryService acpPeerRegistryService;
    private final ExternalTeamMcpRegistry teamMcpRegistry;
    private final ExternalCollaborationPolicy policy;
    /** 外部链路提示词：只放当前渲染语法与角色话术，只进新建远端会话首轮前缀。 */
    private final ExternalAcpPromptComposer promptComposer;

    @Autowired
    public ExternalCollaborationBootstrapFactory(TeamService teamService,
                                                 AgentService agentService,
                                                 AcpPeerRegistryService acpPeerRegistryService,
                                                 ExternalTeamMcpRegistry teamMcpRegistry,
                                                 ExternalCollaborationPolicy policy,
                                                 ExternalAcpPromptComposer promptComposer) {
        this.teamService = teamService;
        this.agentService = agentService;
        this.acpPeerRegistryService = acpPeerRegistryService;
        this.teamMcpRegistry = teamMcpRegistry;
        this.policy = policy;
        this.promptComposer = promptComposer;
    }

    /** 按团队档位装配回调 MCP 与首轮前缀；执行者解析不到时撤销旧令牌并返回 {@code NONE}。 */
    public AcpClient.SessionBootstrap buildBootstrap(RuntimeContext context, long historyRevision, int serverPort) {
        if (context.teamId() != null) {
            return buildTeamCommanderBootstrap(context, historyRevision, serverPort);
        }
        return buildGeneralDelegationBootstrap(context, historyRevision, serverPort);
    }

    private AcpClient.SessionBootstrap buildTeamCommanderBootstrap(RuntimeContext context,
                                                                   long historyRevision,
                                                                   int serverPort) {
        ExecutionContext ec = context.executionContext();
        long rootSessionId = ec.rootSessionId();
        Long teamId = context.teamId();
        Long commanderAgentId = context.agentId();
        // 团队档位由调用方按 teamId != null 分流，这里只剩「指挥者身份是否落到本次上下文」。
        if (commanderAgentId == null) {
            return revokeAndNone(rootSessionId);
        }
        TeamVO team = teamService.findById(teamId).getData();
        if (team == null) {
            return revokeAndNone(rootSessionId);
        }
        AgentVO commander = agentService.findById(commanderAgentId).getData();
        if (commander == null) {
            return revokeAndNone(rootSessionId);
        }
        String token = teamMcpRegistry.registerOrUpdate(new TeamMcpBinding(
                rootSessionId, teamId, commanderAgentId, ec.executionId(), context.turnId(), ec.cwd(),
                effectivePermissionMode(ec), historyRevision));
        AcpClient.McpServerSpec server = new AcpClient.McpServerSpec(
                COLLAB_MCP_SERVER_NAME, collabEndpoint(serverPort), Map.of("Authorization", "Bearer " + token));
        String teamDesc = team.getDescription() != null && !team.getDescription().isBlank()
                ? team.getDescription() : team.getName();
        String rolePrompt = TeamPromptComposer.commanderPrompt(
                personaWithLeadIn(commander.getPrompt(), COMMANDER_LEAD_IN),
                TeamPromptComposer.TeamContext.commander(team.getAgents(), commanderAgentId, rootSessionId, teamDesc));
        return new AcpClient.SessionBootstrap(List.of(server), composePrefix(rolePrompt));
    }

    private AcpClient.SessionBootstrap buildGeneralDelegationBootstrap(RuntimeContext context,
                                                                       long historyRevision,
                                                                       int serverPort) {
        ExecutionContext ec = context.executionContext();
        long rootSessionId = ec.rootSessionId();
        Long executorAgentId = context.agentId();
        AcpPeer peer = context.externalPeer();
        if (executorAgentId == null || peer == null) {
            return revokeAndNone(rootSessionId);
        }
        AgentVO executor = agentService.findById(executorAgentId).getData();
        if (executor == null) {
            return revokeAndNone(rootSessionId);
        }
        String persona = Objects.toString(executor.getPrompt(), "").trim();
        if (!policy.subAgentModeEnabled()) {
            return revokeToPersonaPrefix(rootSessionId, persona);
        }
        if (!acpPeerRegistryService.supportsMcpHttp(peer.getPeerKey())) {
            log.warn("外部 ACP 单聊已开启通用委派但节点不支持 MCP HTTP，已降级为普通外部单聊: peerKey={}, rootSessionId={}",
                    peer.getPeerKey(), rootSessionId);
            return revokeToPersonaPrefix(rootSessionId, persona);
        }
        List<AgentVO> targets = ExternalCollaborationPolicy.filterDelegatableTargets(
                agentService.listDelegatable().getData(), executorAgentId);
        if (targets.isEmpty()) {
            log.debug("外部 ACP 单聊已开启通用委派但无可用可委派目标（已排除自身），跳过注入 MCP: agentId={}, rootSessionId={}",
                    executorAgentId, rootSessionId);
            return revokeToPersonaPrefix(rootSessionId, persona);
        }
        String token = teamMcpRegistry.registerOrUpdate(new TeamMcpBinding(
                rootSessionId, null, executorAgentId, ec.executionId(), context.turnId(), ec.cwd(),
                effectivePermissionMode(ec), historyRevision));
        AcpClient.McpServerSpec server = new AcpClient.McpServerSpec(
                COLLAB_MCP_SERVER_NAME, collabEndpoint(serverPort), Map.of("Authorization", "Bearer " + token));
        String rolePrompt = TeamPromptComposer.soloPrompt(personaWithLeadIn(persona, DELEGATION_LEAD_IN), targets);
        return new AcpClient.SessionBootstrap(List.of(server), composePrefix(rolePrompt));
    }

    /**
     * 协作 MCP 门禁未过：撤销上一轮签发的回调令牌、不注入 MCP，但「渲染语法 + 执行者人设」前缀照发。
     *
     * <p>渲染语法讲的是我们界面认哪种 Markdown 写法，与能不能委派无关；不下发的话外部智能体
     * 写出的本地文件链接、图表、代码围栏都不会被渲染成组件。</p>
     */
    private AcpClient.SessionBootstrap revokeToPersonaPrefix(long rootSessionId, String persona) {
        teamMcpRegistry.revokeSession(rootSessionId);
        return new AcpClient.SessionBootstrap(List.of(), composePrefix(persona));
    }

    /** 连执行者（团队档还包括团队/指挥者）都解析不到：什么都不注入，只撤销旧回调令牌。 */
    private AcpClient.SessionBootstrap revokeAndNone(long rootSessionId) {
        teamMcpRegistry.revokeSession(rootSessionId);
        return AcpClient.SessionBootstrap.NONE;
    }

    /** 人设位：执行者自己配置的人设在前，链路说明（协作工具的 MCP 来源）在后；人设为空时只留链路说明。 */
    private static String personaWithLeadIn(String persona, String leadIn) {
        String trimmed = Objects.toString(persona, "").trim();
        return trimmed.isEmpty() ? leadIn : trimmed + "\n" + leadIn;
    }

    private String composePrefix(String rolePrompt) {
        return promptComposer.compose(new ExternalAcpPromptComposer.Request(rolePrompt));
    }

    private static AgentPermissionMode effectivePermissionMode(ExecutionContext ec) {
        return ec.permissionMode() != null ? ec.permissionMode() : AgentPermissionMode.DELEGATED_APPROVAL;
    }

    private static String collabEndpoint(int serverPort) {
        return "http://127.0.0.1:" + serverPort + ExternalTeamMcpRegistry.ENDPOINT_PATH;
    }
}
