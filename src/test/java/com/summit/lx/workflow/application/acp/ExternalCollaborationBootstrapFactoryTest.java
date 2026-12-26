package com.summit.lx.workflow.application.acp;

import com.summit.lx.acp.application.AcpPeerRegistryService;
import com.summit.lx.acp.application.port.AcpClient;
import com.summit.lx.acp.domain.AcpPeer;
import com.summit.lx.agent.application.service.AgentService;
import com.summit.lx.agent.application.vo.AgentVO;
import com.summit.ddd.application.vo.Result;
import com.summit.lx.shared.model.AgentPermissionMode;
import com.summit.lx.team.application.service.TeamService;
import com.summit.lx.user_configs.application.service.SettingsProvider;
import com.summit.lx.user_configs.application.vo.SettingsView;
import com.summit.lx.workflow.application.acp.ExternalTeamMcpRegistry.CollaborationScope;
import com.summit.lx.workflow.application.acp.ExternalTeamMcpRegistry.TeamMcpBinding;
import com.summit.lx.workflow.application.chat.ExecutionContext;
import com.summit.lx.workflow.application.chat.RuntimeContext;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 外部 ACP 协作引导装配与自动唤醒判据单元测试：
 * 锁死通用委派的四道安全准入门禁（subAgentMode、supportsMcpHttp、排除自身、空目标短路）与旧令牌撤销。
 */
class ExternalCollaborationBootstrapFactoryTest {

    @Test
    void generalDelegationInjectsMcpExcludesSelfAndRevokesOnGateFailure() {
        TeamService teamService = mock(TeamService.class);
        AgentService agentService = mock(AgentService.class);
        SettingsProvider settingsProvider = mock(SettingsProvider.class);
        AcpPeerRegistryService peerRegistry = mock(AcpPeerRegistryService.class);
        ExternalTeamMcpRegistry mcpRegistry = new ExternalTeamMcpRegistry();

        ExternalCollaborationBootstrapFactory factory = ExternalCollaborationBootstrapFactory.builder()
                .teamService(teamService)
                .agentService(agentService)
                .settingsProvider(settingsProvider)
                .acpPeerRegistryService(peerRegistry)
                .teamMcpRegistry(mcpRegistry)
                .build();

        AgentVO selfAgent = new AgentVO();
        selfAgent.setId(300L);
        selfAgent.setName("Antigravity-Self");
        selfAgent.setDescription("当前执行者自身");
        selfAgent.setDelegatable(true);

        AgentVO workerAgent = new AgentVO();
        workerAgent.setId(301L);
        workerAgent.setName("Coder-Worker");
        workerAgent.setDescription("通用编码子代理");
        workerAgent.setDelegatable(true);

        RuntimeContext ctx = externalSoloContext(100L, 300L, "antigravity");

        // 1) 全部门禁满足：签发 GENERAL_DELEGATION 令牌、注入 /internal/acp-collab-mcp、名册排除自身
        mockSubAgentMode(settingsProvider, true);
        when(peerRegistry.supportsMcpHttp("antigravity")).thenReturn(true);
        when(agentService.listDelegatable()).thenReturn(Result.success(List.of(selfAgent, workerAgent)));

        AcpClient.SessionBootstrap bootstrap = factory.buildBootstrap(ctx, 1L, 8089);
        assertNotEquals(AcpClient.SessionBootstrap.NONE, bootstrap);
        assertEquals(1, bootstrap.mcpServers().size());
        AcpClient.McpServerSpec spec = bootstrap.mcpServers().get(0);
        assertEquals("lingxi-collab", spec.name());
        assertEquals("http://127.0.0.1:8089/internal/acp-collab-mcp", spec.url());
        String issuedToken = spec.headers().get("Authorization").substring("Bearer ".length());
        TeamMcpBinding binding = mcpRegistry.resolve(issuedToken).orElseThrow();
        assertEquals(CollaborationScope.GENERAL_DELEGATION, binding.scope());
        assertNull(binding.teamId());
        assertTrue(bootstrap.initialSystemPrefix().contains("Coder-Worker"), "可委派名册应包含其他通用子代理");
        assertFalse(bootstrap.initialSystemPrefix().contains("Antigravity-Self"), "可委派名册必须排除调用者自身");

        // 2) 节点不支持 MCP HTTP：降级返回 NONE 并撤销已有令牌
        when(peerRegistry.supportsMcpHttp("antigravity")).thenReturn(false);
        assertEquals(AcpClient.SessionBootstrap.NONE, factory.buildBootstrap(ctx, 2L, 8089));
        assertTrue(mcpRegistry.resolve(issuedToken).isEmpty(), "降级后必须撤销旧回调令牌");

        // 3) 仅有自身可委派（排除自身后为空）：返回 NONE 并撤销旧令牌
        when(peerRegistry.supportsMcpHttp("antigravity")).thenReturn(true);
        String tokenBeforeEmpty = registerSoloToken(mcpRegistry, 100L, 300L);
        when(agentService.listDelegatable()).thenReturn(Result.success(List.of(selfAgent)));
        assertEquals(AcpClient.SessionBootstrap.NONE, factory.buildBootstrap(ctx, 3L, 8089));
        assertTrue(mcpRegistry.resolve(tokenBeforeEmpty).isEmpty(), "无可用委派目标时必须撤销旧回调令牌");

        // 4) subAgentMode 关闭：返回 NONE 并撤销旧令牌
        String tokenBeforeDisable = registerSoloToken(mcpRegistry, 100L, 300L);
        when(agentService.listDelegatable()).thenReturn(Result.success(List.of(selfAgent, workerAgent)));
        mockSubAgentMode(settingsProvider, false);
        assertEquals(AcpClient.SessionBootstrap.NONE, factory.buildBootstrap(ctx, 4L, 8089));
        assertTrue(mcpRegistry.resolve(tokenBeforeDisable).isEmpty(), "关闭 subAgentMode 后必须撤销旧回调令牌");
    }

    @Test
    void allowsExternalAutoWakeupFollowsSinglePredicateAcrossTeamAndSolo() {
        SettingsProvider settingsProvider = mock(SettingsProvider.class);
        ExternalCollaborationBootstrapFactory factory = ExternalCollaborationBootstrapFactory.builder()
                .settingsProvider(settingsProvider)
                .build();

        RuntimeContext teamCommander = mock(RuntimeContext.class);
        when(teamCommander.isExternalTeamCommander()).thenReturn(true);
        RuntimeContext externalSolo = mock(RuntimeContext.class);
        when(externalSolo.isExternalTeamCommander()).thenReturn(false);
        when(externalSolo.isExternalGeneralDelegation()).thenReturn(true);
        RuntimeContext localRoot = mock(RuntimeContext.class);
        when(localRoot.isExternalTeamCommander()).thenReturn(false);
        when(localRoot.isExternalGeneralDelegation()).thenReturn(false);

        mockSubAgentMode(settingsProvider, false);
        assertTrue(factory.allowsExternalAutoWakeup(teamCommander), "外部团队指挥者不受 subAgentMode 影响");
        assertFalse(factory.allowsExternalAutoWakeup(externalSolo), "关闭 subAgentMode 时外部单聊不自动唤醒");
        assertFalse(factory.allowsExternalAutoWakeup(localRoot));

        mockSubAgentMode(settingsProvider, true);
        assertTrue(factory.allowsExternalAutoWakeup(externalSolo), "开启 subAgentMode 时外部单聊允许自动唤醒");
        assertFalse(factory.allowsExternalAutoWakeup(localRoot));
    }

    private static RuntimeContext externalSoloContext(long rootSessionId, long agentId, String peerKey) {
        RuntimeContext ctx = mock(RuntimeContext.class);
        AcpPeer peer = mock(AcpPeer.class);
        when(peer.getPeerKey()).thenReturn(peerKey);
        when(ctx.teamId()).thenReturn(null);
        when(ctx.agentId()).thenReturn(agentId);
        when(ctx.turnId()).thenReturn(500L);
        when(ctx.externalPeer()).thenReturn(peer);
        when(ctx.executionContext()).thenReturn(ExecutionContext.root(
                rootSessionId, "400", "/repo", null, AgentPermissionMode.DELEGATED_APPROVAL));
        return ctx;
    }

    private static void mockSubAgentMode(SettingsProvider provider, boolean enabled) {
        SettingsView view = mock(SettingsView.class);
        when(view.subAgentMode()).thenReturn(enabled);
        when(provider.current()).thenReturn(Optional.of(view));
    }

    private static String registerSoloToken(ExternalTeamMcpRegistry registry, long rootSessionId, long agentId) {
        return registry.registerOrUpdate(new TeamMcpBinding(
                rootSessionId, null, agentId, "400", 500L, "/repo", AgentPermissionMode.DELEGATED_APPROVAL, 1L));
    }
}
