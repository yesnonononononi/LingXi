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

/**
 * 外部 ACP 协作根会话的回调 MCP 引导装配：团队指挥者（4 工具）与单聊通用委派（2 工具）的
 * {@link AcpClient.SessionBootstrap}。
 *
 * <p>本类只回答「按当前上下文能装配出什么」。判据（委派开关、自动唤醒资格、可委派目录过滤）
 * 统一在 {@link ExternalCollaborationPolicy}，避免装配与授权判断各写一份。</p>
 */
@Slf4j
@Component
public class ExternalCollaborationBootstrapFactory {

    private final TeamService teamService;
    private final AgentService agentService;
    private final AcpPeerRegistryService acpPeerRegistryService;
    private final ExternalTeamMcpRegistry teamMcpRegistry;
    private final ExternalCollaborationPolicy policy;

    @Autowired
    public ExternalCollaborationBootstrapFactory(TeamService teamService,
                                                 AgentService agentService,
                                                 AcpPeerRegistryService acpPeerRegistryService,
                                                 ExternalTeamMcpRegistry teamMcpRegistry,
                                                 ExternalCollaborationPolicy policy) {
        this.teamService = teamService;
        this.agentService = agentService;
        this.acpPeerRegistryService = acpPeerRegistryService;
        this.teamMcpRegistry = teamMcpRegistry;
        this.policy = policy;
    }

    /** 为外部 ACP 根会话构造首轮 MCP 回调与协作名册引导；不满足条件时撤销旧令牌并返回 {@code NONE}。 */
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
        if (!policy.subAgentModeEnabled()) {
            return revokeAndNone(rootSessionId);
        }
        if (executorAgentId == null || peer == null) {
            return revokeAndNone(rootSessionId);
        }
        if (!acpPeerRegistryService.supportsMcpHttp(peer.getPeerKey())) {
            log.warn("外部 ACP 单聊已开启通用委派但节点不支持 MCP HTTP，已降级为普通外部单聊: peerKey={}, rootSessionId={}",
                    peer.getPeerKey(), rootSessionId);
            return revokeAndNone(rootSessionId);
        }
        List<AgentVO> targets = ExternalCollaborationPolicy.filterDelegatableTargets(
                agentService.listDelegatable().getData(), executorAgentId);
        if (targets.isEmpty()) {
            log.debug("外部 ACP 单聊已开启通用委派但无可用可委派目标（已排除自身），跳过注入 MCP: agentId={}, rootSessionId={}",
                    executorAgentId, rootSessionId);
            return revokeAndNone(rootSessionId);
        }
        String token = teamMcpRegistry.registerOrUpdate(new TeamMcpBinding(
                rootSessionId, null, executorAgentId, ec.executionId(), context.turnId(), ec.cwd(),
                effectivePermissionMode(ec), historyRevision));
        AcpClient.McpServerSpec server = new AcpClient.McpServerSpec(
                "lingxi-collab", collabEndpoint(serverPort), Map.of("Authorization", "Bearer " + token));
        String rosterPrefix = TeamPromptComposer.soloPrompt(
                "You are operating as a LingXi agent with delegation MCP tools (`call_sub_agent`, `send_mail_to_agent`, `peek_teammate_state`, `terminate_sub_agent`) exposed by the `lingxi-collab` MCP server.",
                targets);
        return new AcpClient.SessionBootstrap(List.of(server), rosterPrefix);
    }

    /** 准入门禁未过：撤销上一轮签发的回调令牌，回落到不注入 MCP 的普通会话。 */
    private AcpClient.SessionBootstrap revokeAndNone(long rootSessionId) {
        teamMcpRegistry.revokeSession(rootSessionId);
        return AcpClient.SessionBootstrap.NONE;
    }

    private static AgentPermissionMode effectivePermissionMode(ExecutionContext ec) {
        return ec.permissionMode() != null ? ec.permissionMode() : AgentPermissionMode.DELEGATED_APPROVAL;
    }

    private static String collabEndpoint(int serverPort) {
        return "http://127.0.0.1:" + serverPort + ExternalTeamMcpRegistry.ENDPOINT_PATH;
    }
}
