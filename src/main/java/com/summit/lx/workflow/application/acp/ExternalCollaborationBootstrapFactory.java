package com.summit.lx.workflow.application.acp;

import com.summit.lx.acp.application.AcpPeerRegistryService;
import com.summit.lx.acp.application.port.AcpClient;
import com.summit.lx.acp.domain.AcpPeer;
import com.summit.lx.agent.application.service.AgentService;
import com.summit.lx.agent.application.vo.AgentVO;
import com.summit.lx.shared.model.AgentPermissionMode;
import com.summit.lx.team.application.service.TeamService;
import com.summit.lx.team.application.vo.TeamVO;
import com.summit.lx.user_configs.application.service.SettingsProvider;
import com.summit.lx.user_configs.application.vo.SettingsView;
import com.summit.lx.workflow.application.acp.ExternalTeamMcpRegistry.TeamMcpBinding;
import com.summit.lx.workflow.application.chat.ExecutionContext;
import com.summit.lx.workflow.application.chat.RuntimeContext;
import com.summit.lx.workflow.application.chat.TeamPromptComposer;
import lombok.Builder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * 外部 ACP 协作根会话的回调 MCP 引导装配与统一判据工厂。
 *
 * <p>收口三项协作职责，消除多处各自查设置与重复拼装端点 URL：</p>
 * <ul>
 *   <li>团队指挥者（4 工具）与单聊通用委派（2 工具）的 {@link AcpClient.SessionBootstrap} 装配；</li>
 *   <li>外部协作根会话自动唤醒/续跑资格的单一判据（{@link #allowsExternalAutoWakeup}、{@link #subAgentModeEnabled}）；</li>
 *   <li>通用可委派目录排除自身（{@link #filterDelegatableTargets}），与本地单聊委派保持同口径。</li>
 * </ul>
 */
@Slf4j
@Component
@Builder
public class ExternalCollaborationBootstrapFactory {

    private final TeamService teamService;
    private final AgentService agentService;
    private final SettingsProvider settingsProvider;
    private final AcpPeerRegistryService acpPeerRegistryService;
    private final ExternalTeamMcpRegistry teamMcpRegistry;

    @Autowired
    public ExternalCollaborationBootstrapFactory(TeamService teamService,
                                                 AgentService agentService,
                                                 SettingsProvider settingsProvider,
                                                 AcpPeerRegistryService acpPeerRegistryService,
                                                 ExternalTeamMcpRegistry teamMcpRegistry) {
        this.teamService = teamService;
        this.agentService = agentService;
        this.settingsProvider = settingsProvider;
        this.acpPeerRegistryService = acpPeerRegistryService;
        this.teamMcpRegistry = teamMcpRegistry;
    }

    /** 全局通用子代理委派开关：单一读取入口，未配置时默认关闭。 */
    public boolean subAgentModeEnabled() {
        return settingsProvider != null && settingsProvider.current()
                .map(SettingsView::subAgentMode)
                .orElse(false);
    }

    /**
     * 外部根会话是否允许在子代理完工后自动唤醒/续跑：
     * 团队指挥者恒允许，单聊外部根会话仅在开启 {@code subAgentMode} 时允许。
     */
    public boolean allowsExternalAutoWakeup(RuntimeContext context) {
        if (context == null) {
            return false;
        }
        return context.isExternalTeamCommander()
                || (context.isExternalGeneralDelegation() && subAgentModeEnabled());
    }

    /** 为外部 ACP 根会话构造首轮 MCP 回调与协作名册引导；不满足条件时撤销旧令牌并返回 {@code NONE}。 */
    public AcpClient.SessionBootstrap buildBootstrap(RuntimeContext context, long historyRevision, int serverPort) {
        if (context == null || teamMcpRegistry == null) {
            return AcpClient.SessionBootstrap.NONE;
        }
        if (context.teamId() != null) {
            return buildTeamCommanderBootstrap(context, historyRevision, serverPort);
        }
        return buildGeneralDelegationBootstrap(context, historyRevision, serverPort);
    }

    /** 从通用可委派目录中排除调用者自身，本地与外部单聊共用同一过滤规则。 */
    public static List<AgentVO> filterDelegatableTargets(List<AgentVO> allTargets, Long selfAgentId) {
        if (allTargets == null || allTargets.isEmpty()) {
            return List.of();
        }
        return allTargets.stream()
                .filter(agent -> agent != null && (selfAgentId == null || !selfAgentId.equals(agent.getId())))
                .toList();
    }

    private AcpClient.SessionBootstrap buildTeamCommanderBootstrap(RuntimeContext context,
                                                                   long historyRevision,
                                                                   int serverPort) {
        ExecutionContext ec = context.executionContext();
        long rootSessionId = ec.rootSessionId();
        Long teamId = context.teamId();
        Long commanderAgentId = context.agentId();
        if (teamId == null || commanderAgentId == null || teamService == null) {
            return AcpClient.SessionBootstrap.NONE;
        }
        TeamVO team = teamService.findById(teamId).getData();
        if (team == null) {
            return AcpClient.SessionBootstrap.NONE;
        }
        String token = teamMcpRegistry.registerOrUpdate(new TeamMcpBinding(
                rootSessionId, teamId, commanderAgentId, ec.executionId(), context.turnId(), ec.cwd(),
                effectivePermissionMode(ec), historyRevision));
        AcpClient.McpServerSpec server = new AcpClient.McpServerSpec(
                "lingxi-team", collabEndpoint(serverPort), Map.of("Authorization", "Bearer " + token));
        String teamDesc = team.getDescription() != null && !team.getDescription().isBlank()
                ? team.getDescription() : team.getName();
        String rosterPrefix = TeamPromptComposer.commanderPrompt(
                "You are operating as a LingXi team commander with MCP tools (`call_sub_agent`, `send_mail_to_agent`, `peek_teammate_state`, `terminate_sub_agent`) exposed by the `lingxi-team` MCP server.",
                TeamPromptComposer.TeamContext.commander(team.getAgents(), commanderAgentId, rootSessionId, teamDesc));
        return new AcpClient.SessionBootstrap(List.of(server), rosterPrefix);
    }

    private AcpClient.SessionBootstrap buildGeneralDelegationBootstrap(RuntimeContext context,
                                                                       long historyRevision,
                                                                       int serverPort) {
        ExecutionContext ec = context.executionContext();
        long rootSessionId = ec.rootSessionId();
        Long executorAgentId = context.agentId();
        AcpPeer peer = context.externalPeer();
        if (!subAgentModeEnabled()) {
            teamMcpRegistry.revokeSession(rootSessionId);
            return AcpClient.SessionBootstrap.NONE;
        }
        if (executorAgentId == null || agentService == null || peer == null) {
            teamMcpRegistry.revokeSession(rootSessionId);
            return AcpClient.SessionBootstrap.NONE;
        }
        if (!supportsMcpHttp(peer.getPeerKey())) {
            log.warn("外部 ACP 单聊已开启通用委派但节点不支持 MCP HTTP，已降级为普通外部单聊: peerKey={}, rootSessionId={}",
                    peer.getPeerKey(), rootSessionId);
            teamMcpRegistry.revokeSession(rootSessionId);
            return AcpClient.SessionBootstrap.NONE;
        }
        List<AgentVO> targets = filterDelegatableTargets(agentService.listDelegatable().getData(), executorAgentId);
        if (targets.isEmpty()) {
            log.debug("外部 ACP 单聊已开启通用委派但无可用可委派目标（已排除自身），跳过注入 MCP: agentId={}, rootSessionId={}",
                    executorAgentId, rootSessionId);
            teamMcpRegistry.revokeSession(rootSessionId);
            return AcpClient.SessionBootstrap.NONE;
        }
        String token = teamMcpRegistry.registerOrUpdate(new TeamMcpBinding(
                rootSessionId, null, executorAgentId, ec.executionId(), context.turnId(), ec.cwd(),
                effectivePermissionMode(ec), historyRevision));
        AcpClient.McpServerSpec server = new AcpClient.McpServerSpec(
                "lingxi-collab", collabEndpoint(serverPort), Map.of("Authorization", "Bearer " + token));
        String rosterPrefix = TeamPromptComposer.soloPrompt(
                "You are operating as a LingXi agent with delegation MCP tools (`call_sub_agent`, `terminate_sub_agent`) exposed by the `lingxi-collab` MCP server.",
                targets);
        return new AcpClient.SessionBootstrap(List.of(server), rosterPrefix);
    }

    private boolean supportsMcpHttp(String peerKey) {
        return acpPeerRegistryService != null && acpPeerRegistryService.supportsMcpHttp(peerKey);
    }

    private static AgentPermissionMode effectivePermissionMode(ExecutionContext ec) {
        return ec.permissionMode() != null ? ec.permissionMode() : AgentPermissionMode.DELEGATED_APPROVAL;
    }

    private static String collabEndpoint(int serverPort) {
        return "http://127.0.0.1:" + serverPort + ExternalTeamMcpRegistry.ENDPOINT_PATH;
    }
}
