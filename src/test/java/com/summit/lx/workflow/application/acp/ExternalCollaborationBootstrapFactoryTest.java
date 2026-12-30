package com.summit.lx.workflow.application.acp;

import com.summit.ddd.application.vo.Result;
import com.summit.lx.acp.application.AcpPeerRegistryService;
import com.summit.lx.acp.application.port.AcpClient;
import com.summit.lx.acp.domain.AcpPeer;
import com.summit.lx.agent.application.service.AgentService;
import com.summit.lx.agent.application.vo.AgentVO;
import com.summit.lx.shared.model.AgentPermissionMode;
import com.summit.lx.team.application.service.TeamService;
import com.summit.lx.team.application.vo.TeamAgentVO;
import com.summit.lx.team.application.vo.TeamVO;
import com.summit.lx.user_configs.application.service.SettingsProvider;
import com.summit.lx.user_configs.application.vo.SettingsView;
import com.summit.lx.workflow.application.acp.ExternalTeamMcpRegistry.CollaborationScope;
import com.summit.lx.workflow.application.chat.RenderSyntaxPrompt;
import com.summit.lx.workflow.application.acp.ExternalTeamMcpRegistry.TeamMcpBinding;
import com.summit.lx.workflow.application.chat.ExecutionContext;
import com.summit.lx.workflow.application.chat.RuntimeContext;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 外部 ACP 协作引导装配单元测试：锁死两档装配（团队指挥者 / 通用委派）的
 * MCP Server 名（统一 lingxi-collab）、端点、令牌档位，以及首轮前缀（渲染语法 + 人设职责）
 * 与通用委派四道准入门禁、旧令牌撤销。
 */
class ExternalCollaborationBootstrapFactoryTest {

    @Test
    void generalDelegationInjectsMcpExcludesSelfAndRevokesOnGateFailure() {
        Fixture fixture = new Fixture();
        AgentVO selfAgent = agent(300L, "Antigravity-Self", "当前执行者自身");
        selfAgent.setPrompt("外部执行体人设");
        AgentVO workerAgent = agent(301L, "Coder-Worker", "通用编码子代理");
        RuntimeContext ctx = externalSoloContext(100L, 300L, "antigravity");
        when(fixture.agentService.findById(300L)).thenReturn(Result.success(selfAgent));

        // 1) 全部门禁满足：签发 GENERAL_DELEGATION 令牌、注入 /internal/acp-collab-mcp、名册排除自身
        fixture.mockSubAgentMode(true);
        when(fixture.peerRegistry.supportsMcpHttp("antigravity")).thenReturn(true);
        when(fixture.agentService.listDelegatable()).thenReturn(Result.success(List.of(selfAgent, workerAgent)));

        AcpClient.SessionBootstrap bootstrap = fixture.factory.buildBootstrap(ctx, 1L, 8089);
        assertNotEquals(AcpClient.SessionBootstrap.NONE, bootstrap);
        assertEquals(1, bootstrap.mcpServers().size());
        AcpClient.McpServerSpec spec = bootstrap.mcpServers().get(0);
        assertEquals("lingxi-collab", spec.name());
        assertEquals("http://127.0.0.1:8089/internal/acp-collab-mcp", spec.url());
        TeamMcpBinding binding = fixture.resolveBinding(spec);
        assertEquals(CollaborationScope.GENERAL_DELEGATION, binding.scope());
        assertNull(binding.teamId());
        assertTrue(bootstrap.initialSystemPrefix().startsWith(RenderSyntaxPrompt.SECTION + "\n\n外部执行体人设\n"),
                "首轮前缀必须以当前渲染语法 + 执行体人设开头");
        assertTrue(bootstrap.initialSystemPrefix().contains("exposed by the `lingxi-collab` MCP server."),
                "链路说明必须跟在人设后，指向合并后的协作 MCP 服务");
        assertTrue(bootstrap.initialSystemPrefix().contains("SUB-AGENT DELEGATION"), "门禁全过时附通用委派话术");
        assertTrue(bootstrap.initialSystemPrefix().contains("Coder-Worker"), "可委派名册应包含其他通用子代理");
        assertFalse(bootstrap.initialSystemPrefix().contains("Antigravity-Self"), "可委派名册必须排除调用者自身");

        // 2) 节点不支持 MCP HTTP：不注入 MCP 并撤销已有令牌，但「渲染语法 + 人设」前缀照发
        when(fixture.peerRegistry.supportsMcpHttp("antigravity")).thenReturn(false);
        AcpClient.SessionBootstrap degraded = fixture.factory.buildBootstrap(ctx, 2L, 8089);
        assertTrue(degraded.mcpServers().isEmpty(), "门禁未过不注入 MCP");
        assertEquals(RenderSyntaxPrompt.SECTION + "\n\n外部执行体人设", degraded.initialSystemPrefix(),
                "门禁未过只留渲染语法与人设，不给不存在的委派话术");
        assertTrue(fixture.mcpRegistry.resolve(fixture.tokenOf(spec)).isEmpty(), "降级后必须撤销旧回调令牌");

        // 3) 仅有自身可委派（排除自身后为空）：同样不注入 MCP、撤销旧令牌，但前缀照发
        when(fixture.peerRegistry.supportsMcpHttp("antigravity")).thenReturn(true);
        String tokenBeforeEmpty = fixture.registerSoloToken(100L, 300L);
        when(fixture.agentService.listDelegatable()).thenReturn(Result.success(List.of(selfAgent)));
        AcpClient.SessionBootstrap noTargets = fixture.factory.buildBootstrap(ctx, 3L, 8089);
        assertTrue(noTargets.mcpServers().isEmpty());
        assertEquals(RenderSyntaxPrompt.SECTION + "\n\n外部执行体人设", noTargets.initialSystemPrefix());
        assertTrue(fixture.mcpRegistry.resolve(tokenBeforeEmpty).isEmpty(), "无可用委派目标时必须撤销旧回调令牌");

        // 4) subAgentMode 关闭：同样不注入 MCP、撤销旧令牌，但前缀照发
        String tokenBeforeDisable = fixture.registerSoloToken(100L, 300L);
        when(fixture.agentService.listDelegatable()).thenReturn(Result.success(List.of(selfAgent, workerAgent)));
        fixture.mockSubAgentMode(false);
        AcpClient.SessionBootstrap disabled = fixture.factory.buildBootstrap(ctx, 4L, 8089);
        assertTrue(disabled.mcpServers().isEmpty());
        assertEquals(RenderSyntaxPrompt.SECTION + "\n\n外部执行体人设", disabled.initialSystemPrefix());
        assertTrue(fixture.mcpRegistry.resolve(tokenBeforeDisable).isEmpty(), "关闭 subAgentMode 后必须撤销旧回调令牌");

        // 5) 连执行者都解析不到：什么都不注入
        fixture.mockSubAgentMode(true);
        when(fixture.agentService.findById(300L)).thenReturn(Result.success(null));
        assertEquals(AcpClient.SessionBootstrap.NONE, fixture.factory.buildBootstrap(ctx, 5L, 8089));
    }

    @Test
    void teamCommanderInjectsTeamServerAndSkipsWhenTeamMissing() {
        Fixture fixture = new Fixture();
        AgentVO commander = agent(300L, "指挥者", "团队指挥");
        commander.setPrompt("指挥者人设");
        AgentVO member = agent(301L, "测试成员", "验证回归用例");
        TeamVO team = TeamVO.builder().id(200L).commanderAgentId(300L).description("开发团队")
                .teamAgents(List.of(
                        TeamAgentVO.builder().agentId(300L).responsibility("外部主理统筹").agent(commander).build(),
                        TeamAgentVO.builder().agentId(301L).responsibility("专责端到端验收").agent(member).build()))
                .build();
        when(fixture.teamService.findById(200L)).thenReturn(Result.success(team));
        when(fixture.agentService.findById(300L)).thenReturn(Result.success(commander));

        RuntimeContext ctx = teamContext(100L, 200L, 300L);
        AcpClient.SessionBootstrap bootstrap = fixture.factory.buildBootstrap(ctx, 1L, 8089);

        assertNotEquals(AcpClient.SessionBootstrap.NONE, bootstrap);
        assertEquals(1, bootstrap.mcpServers().size());
        AcpClient.McpServerSpec spec = bootstrap.mcpServers().get(0);
        assertEquals("lingxi-collab", spec.name(), "团队档位与通用委派共用合并后的回调 MCP Server 名");
        assertEquals("http://127.0.0.1:8089/internal/acp-collab-mcp", spec.url());

        TeamMcpBinding binding = fixture.resolveBinding(spec);
        assertEquals(CollaborationScope.TEAM_COMMANDER, binding.scope());
        assertEquals(200L, binding.teamId());
        assertEquals(300L, binding.commanderAgentId());
        assertEquals(AgentPermissionMode.DELEGATED_APPROVAL, binding.permissionMode());
        assertTrue(bootstrap.initialSystemPrefix().startsWith(RenderSyntaxPrompt.SECTION + "\n\n指挥者人设\n"),
                "首轮前缀必须以当前渲染语法 + 指挥者人设开头");
        assertTrue(bootstrap.initialSystemPrefix().contains("exposed by the `lingxi-collab` MCP server."),
                "链路说明必须跟在人设后");
        assertTrue(bootstrap.initialSystemPrefix().contains("Your responsibility in this team: 外部主理统筹"),
                "外部指挥者身份段应注入本团队责任");
        assertTrue(bootstrap.initialSystemPrefix().contains("- id: 301") && bootstrap.initialSystemPrefix().contains("测试成员")
                        && bootstrap.initialSystemPrefix().contains("- responsibility: 专责端到端验收"),
                "团队名册必须列出成员及其责任");
        assertFalse(bootstrap.initialSystemPrefix().contains("验证回归用例"), "已配置责任时名册不回退原描述");
        assertFalse(bootstrap.initialSystemPrefix().contains("- id: 300"), "团队名册必须剔除指挥者自身");

        // 团队不存在：不注入 MCP、撤销已签发令牌，指挥者也随之无从解析
        String issuedToken = fixture.tokenOf(spec);
        when(fixture.teamService.findById(200L)).thenReturn(Result.success(null));
        assertEquals(AcpClient.SessionBootstrap.NONE, fixture.factory.buildBootstrap(ctx, 2L, 8089));
        assertTrue(fixture.mcpRegistry.resolve(issuedToken).isEmpty(), "团队解析不到时必须撤销旧回调令牌");

        // 指挥者人设为空：前缀仍以渲染语法开头，链路说明紧跟其后、不留前导空行
        when(fixture.teamService.findById(200L)).thenReturn(Result.success(team));
        when(fixture.agentService.findById(300L)).thenReturn(Result.success(agent(300L, "指挥者", "团队指挥")));
        assertTrue(fixture.factory.buildBootstrap(ctx, 3L, 8089).initialSystemPrefix().startsWith(
                        RenderSyntaxPrompt.SECTION + "\n\nYou are operating as a LingXi team commander"),
                "空人设时不能拿空段撑出一个多余空行");
    }

    /** 工厂装配的一套协作者：判据用真实的 {@link ExternalCollaborationPolicy}，其余按需 mock。 */
    private static final class Fixture {

        private final TeamService teamService = mock(TeamService.class);
        private final AgentService agentService = mock(AgentService.class);
        private final AcpPeerRegistryService peerRegistry = mock(AcpPeerRegistryService.class);
        private final SettingsProvider settingsProvider = mock(SettingsProvider.class);
        private final ExternalTeamMcpRegistry mcpRegistry = new ExternalTeamMcpRegistry();
        private final ExternalCollaborationBootstrapFactory factory = new ExternalCollaborationBootstrapFactory(
                teamService, agentService, peerRegistry, mcpRegistry,
                new ExternalCollaborationPolicy(settingsProvider), new ExternalAcpPromptComposer());

        private void mockSubAgentMode(boolean enabled) {
            SettingsView view = mock(SettingsView.class);
            when(view.subAgentMode()).thenReturn(enabled);
            when(settingsProvider.current()).thenReturn(Optional.of(view));
        }

        private TeamMcpBinding resolveBinding(AcpClient.McpServerSpec spec) {
            return mcpRegistry.resolve(tokenOf(spec)).orElseThrow();
        }

        private String tokenOf(AcpClient.McpServerSpec spec) {
            return spec.headers().get("Authorization").substring("Bearer ".length());
        }

        private String registerSoloToken(long rootSessionId, long agentId) {
            return mcpRegistry.registerOrUpdate(new TeamMcpBinding(
                    rootSessionId, null, agentId, "400", 500L, "/repo", AgentPermissionMode.DELEGATED_APPROVAL, 1L));
        }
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

    private static RuntimeContext teamContext(long rootSessionId, long teamId, long commanderAgentId) {
        RuntimeContext ctx = mock(RuntimeContext.class);
        when(ctx.teamId()).thenReturn(teamId);
        when(ctx.agentId()).thenReturn(commanderAgentId);
        when(ctx.turnId()).thenReturn(500L);
        when(ctx.executionContext()).thenReturn(ExecutionContext.root(
                rootSessionId, "400", "/repo", null, AgentPermissionMode.DELEGATED_APPROVAL));
        return ctx;
    }

    private static AgentVO agent(long id, String name, String description) {
        AgentVO agent = new AgentVO();
        agent.setId(id);
        agent.setName(name);
        agent.setDescription(description);
        agent.setDelegatable(true);
        return agent;
    }
}
