package com.summit.lx.acp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.ddd.application.vo.Result;
import com.summit.lx.acp.application.AcpPeerRegistryService;
import com.summit.lx.acp.application.AcpPeerRegistryService.PeerView;
import com.summit.lx.acp.application.AcpPeerRegistryService.SavePeerCommand;
import com.summit.lx.acp.domain.AcpPeer;
import com.summit.lx.acp.infrastructure.JsonAcpPeerRepository;
import com.summit.lx.agent.application.service.AgentService;
import com.summit.lx.agent.application.vo.AgentVO;
import com.summit.lx.agent.domain.model.AgentKind;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.acp.application.port.AcpClient;
import com.summit.lx.workflow.application.chat.RenderSyntaxPrompt;
import com.summit.lx.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.delegation.ExternalAsyncDelegationSubmitter;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.result.AsyncDelegationResultRenderer;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.session.SubSessionResolver;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.session.SubSessionTarget;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.CallSubAgentTool;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.SubAgentToolScope;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.*;

class AcpPeerRegistryAndDelegationTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @TempDir
    Path tempDir;

    private JsonAcpPeerRepository repository(String fileName) {
        return new JsonAcpPeerRepository(tempDir.resolve(fileName).toString());
    }

    @Test
    void createPersistsStdioConfigAndManualProbeRecordsAgentInfo() {
        Path configFile = tempDir.resolve("acp-peers.json");
        JsonAcpPeerRepository repository = new JsonAcpPeerRepository(configFile.toString());
        AcpClient acpClient = mock(AcpClient.class);
        when(acpClient.probe(any())).thenReturn(AcpClient.ProbeResult.success(1, "Antigravity ACP Server", "1.2.0"));

        AcpPeerRegistryService registry = new AcpPeerRegistryService(repository, acpClient);
        PeerView created = registry.create(new SavePeerCommand(
                "Antigravity", "Google Antigravity", "agy", List.of("acp"),
                Map.of(), "Google 编码代理", null, "ASK_USER", true));

        assertEquals("antigravity", created.peerKey());
        assertEquals("agy", created.command());
        assertEquals(List.of("acp"), created.args());
        assertEquals("ASK_USER", created.permissionPolicy());
        assertEquals(AcpPeerRegistryService.ProbeStatus.UNKNOWN, created.probeStatus());
        assertTrue(configFile.toFile().exists());

        PeerView probed = registry.probeNow(created.id());
        assertEquals(AcpPeerRegistryService.ProbeStatus.READY, probed.probeStatus());
        assertEquals(1, probed.protocolVersion());
        assertEquals("Antigravity ACP Server", probed.agentName());

        JsonAcpPeerRepository reloaded = new JsonAcpPeerRepository(configFile.toString());
        assertEquals(1, reloaded.findAll().size());
        assertEquals("agy", reloaded.findAll().getFirst().getCommand());
    }

    @Test
    void disabledPeerCannotBeDelegatedAndClosesCachedSessions() {
        AcpClient acpClient = mock(AcpClient.class);
        AcpPeerRegistryService registry = new AcpPeerRegistryService(repository("acp-peers.json"), acpClient);
        PeerView created = registry.create(new SavePeerCommand(
                "codex", "Codex", "npx", List.of("-y", "@agentclientprotocol/codex-acp"),
                Map.of(), "Codex CLI", null, "AUTO_APPROVE", true));

        assertEquals(1, registry.listDelegatablePeers().size());
        registry.toggleEnabled(created.id(), false);

        assertTrue(registry.listDelegatablePeers().isEmpty());
        verify(acpClient).closePeerSessions("codex");
        assertThrows(ClientException.class, () -> registry.requireDelegatable("codex"));
    }

    @Test
    void callSubAgentToolDelegatesToExternalStdioAcpPeer() {
        AcpClient acpClient = mock(AcpClient.class);
        AcpPeerRegistryService registry = new AcpPeerRegistryService(repository("acp-peers.json"), acpClient);
        registry.create(new SavePeerCommand(
                "gemini", "Gemini CLI", "gemini", List.of("--experimental-acp"),
                Map.of(), "Gemini 编码代理", null, "ASK_USER", true));

        AgentVO externalAgent = new AgentVO();
        externalAgent.setId(88L);
        externalAgent.setName("Gemini CLI");
        externalAgent.setKind(AgentKind.EXTERNAL.name());
        externalAgent.setExternalPeerKey("gemini");
        externalAgent.setDelegatable(true);
        externalAgent.setPrompt("外部 Gemini 人设");
        AgentService agentService = mock(AgentService.class);
        when(agentService.findById(88L)).thenReturn(Result.success(externalAgent));

        SubSessionResolver subSessionResolver = mock(SubSessionResolver.class);
        when(subSessionResolver.resolve(eq(42L), eq(externalAgent), anyBoolean(), eq(false)))
                .thenReturn(SubSessionTarget.fresh("90001"));
        SessionExecutionRegistry executionRegistry = mock(SessionExecutionRegistry.class);
        when(executionRegistry.registerPendingChild(eq(42L), eq(90001L), any(), eq("1001"))).thenReturn(true);
        ExternalAsyncDelegationSubmitter externalSubmitter = mock(ExternalAsyncDelegationSubmitter.class);
        AsyncDelegationResultRenderer renderer = new AsyncDelegationResultRenderer(MAPPER);

        SubAgentToolScope scope = mock(SubAgentToolScope.class);
        when(scope.resolveTeamId(any())).thenReturn(null);
        when(scope.resolveRootSessionId(any())).thenReturn(42L);
        when(scope.resolveParentCwd(42L)).thenReturn("/repo");
        CallSubAgentTool tool = new CallSubAgentTool(
                MAPPER, agentService, null, null, subSessionResolver, executionRegistry, scope, null,
                renderer, registry, externalSubmitter);

        ToolExecution execution = mock(ToolExecution.class);
        when(execution.getArgs()).thenReturn("{\"agentId\":88,\"task\":\"fix bug\",\"workDir\":\"/repo\"}");
        when(execution.getExecutionId()).thenReturn("1001");
        when(execution.getAttributes()).thenReturn(Map.of(ExecutionAttributes.SESSION_ID, "42"));
        when(execution.getEventMetaData()).thenReturn(Map.of());

        ToolExecuteResult result = tool.execute(execution);
        assertTrue(result.isSuccess());
        assertTrue(result.getToolOutput().contains("\"runtimeMode\":\"ASYNC\""));
        assertTrue(result.getToolOutput().contains("\"subSessionId\":\"90001\""));
        assertTrue(result.getToolOutput().contains("\"agentId\":88"));
        ArgumentCaptor<ExternalAsyncDelegationSubmitter.ExternalAsyncDelegationTask> captor =
                ArgumentCaptor.forClass(ExternalAsyncDelegationSubmitter.ExternalAsyncDelegationTask.class);
        verify(externalSubmitter).submit(captor.capture());
        ExternalAsyncDelegationSubmitter.ExternalAsyncDelegationTask task = captor.getValue();
        assertEquals(42L, task.rootSessionId());
        assertEquals(90001L, task.numericSubSessionId());
        assertEquals(1001L, task.rootExecutionId());
        assertEquals(Long.valueOf(88L), task.agentId());
        assertEquals("gemini", task.peer().getPeerKey());
        assertEquals(AcpPeer.PermissionPolicy.ASK_USER, task.peer().effectivePermissionPolicy());
        assertEquals(RenderSyntaxPrompt.SECTION + "\n\n外部 Gemini 人设", task.systemPrefix(),
                "外部子代理首轮前缀 = 当前渲染语法 + 被委派 Agent 人设");
    }

    @Test
    void updateAndToggleEnabledUseUpdateByIdWithoutDuplicateRecordId() {
        Path configFile = tempDir.resolve("acp-peers-update.json");
        JsonAcpPeerRepository repository = new JsonAcpPeerRepository(configFile.toString());
        AcpPeerRegistryService registry = new AcpPeerRegistryService(repository, null);

        PeerView created = registry.create(new SavePeerCommand(
                "antigravity", "Google Antigravity", "agy", List.of("acp"),
                Map.of(), "Antigravity", null, "ASK_USER", true));

        PeerView updated = registry.update(created.id(), new SavePeerCommand(
                "antigravity", "Google Antigravity", "D:\\llm-cli\\antigravity\\agy.exe", List.of("acp"),
                Map.of(), "Antigravity", "gemini-2.5-pro", "AUTO_APPROVE", true));

        assertEquals(created.id(), updated.id());
        assertEquals("D:\\llm-cli\\antigravity\\agy.exe", updated.command());
        assertEquals("gemini-2.5-pro", updated.defaultModel());
        assertEquals("AUTO_APPROVE", updated.permissionPolicy());

        PeerView toggled = registry.toggleEnabled(created.id(), false);
        assertFalse(toggled.enabled());

        JsonAcpPeerRepository reloaded = new JsonAcpPeerRepository(configFile.toString());
        assertEquals(1, reloaded.findAll().size());
        assertEquals("D:\\llm-cli\\antigravity\\agy.exe", reloaded.findAll().getFirst().getCommand());
        assertEquals("gemini-2.5-pro", reloaded.findAll().getFirst().getDefaultModel());
        assertFalse(reloaded.findAll().getFirst().isEnabled());
    }

    @Test
    void externalAsyncAcceptanceReceiptMatchesFrontendContract() throws Exception {
        AsyncDelegationResultRenderer renderer = new AsyncDelegationResultRenderer(MAPPER);
        var result = renderer.render("2000123456", 88L, "Google Antigravity");
        assertTrue(result.isSuccess());
        var json = MAPPER.readTree(result.getToolOutput());
        assertEquals("ASYNC", json.get("runtimeMode").asText());
        assertTrue(json.get("delegated").asBoolean());
        assertEquals("2000123456", json.get("subSessionId").asText());
        assertEquals(88L, json.get("agentId").asLong());
        assertEquals("Google Antigravity", json.get("agentName").asText());
        assertFalse(json.has("peerKey"), "统一委派回执不再暴露 peerKey 双轨");
    }
}
