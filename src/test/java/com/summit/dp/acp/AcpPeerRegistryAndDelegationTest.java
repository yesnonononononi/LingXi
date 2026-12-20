package com.summit.dp.acp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.dp.acp.application.AcpPeerRegistryService;
import com.summit.dp.acp.application.AcpPeerRegistryService.PeerView;
import com.summit.dp.acp.application.AcpPeerRegistryService.SavePeerCommand;
import com.summit.dp.acp.domain.AcpPeer;
import com.summit.dp.acp.infrastructure.JsonAcpPeerRepository;
import com.summit.dp.execution.ExecutionAttributes;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.workflow.application.acp.AcpClient;
import com.summit.dp.workflow.application.acp.ExternalAgentDelegationService;
import com.summit.dp.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import com.summit.dp.workflow.infrastructure.tools.sub_agent.delegation.ExternalAsyncDelegationSubmitter;
import com.summit.dp.workflow.infrastructure.tools.sub_agent.result.AsyncDelegationResultRenderer;
import com.summit.dp.workflow.infrastructure.tools.sub_agent.session.SubSessionResolver;
import com.summit.dp.workflow.infrastructure.tools.sub_agent.session.SubSessionTarget;
import com.summit.dp.workflow.infrastructure.tools.sub_agent.CallSubAgentTool;
import com.summit.dp.workflow.infrastructure.tools.sub_agent.SubAgentToolScope;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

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

        ExternalAgentDelegationService delegationService =
                new ExternalAgentDelegationService(registry, acpClient, MAPPER);
        SubSessionResolver subSessionResolver = mock(SubSessionResolver.class);
        when(subSessionResolver.resolveExternal(eq(42L), any(), anyBoolean())).thenReturn(SubSessionTarget.fresh("90001"));
        SessionExecutionRegistry executionRegistry = mock(SessionExecutionRegistry.class);
        when(executionRegistry.registerPendingChild(eq(42L), eq(90001L), any(), eq("1001"))).thenReturn(true);
        ExternalAsyncDelegationSubmitter externalSubmitter = mock(ExternalAsyncDelegationSubmitter.class);
        AsyncDelegationResultRenderer renderer = new AsyncDelegationResultRenderer(MAPPER);

        SubAgentToolScope scope = mock(SubAgentToolScope.class);
        when(scope.resolveRootSessionId(any())).thenReturn(42L);
        when(scope.resolveParentCwd(42L)).thenReturn("/repo");
        CallSubAgentTool tool = new CallSubAgentTool(
                MAPPER, null, null, null, subSessionResolver, executionRegistry, scope, null,
                renderer, delegationService, externalSubmitter);

        ToolExecution execution = mock(ToolExecution.class);
        when(execution.getArgs()).thenReturn("{\"peerKey\":\"gemini\",\"task\":\"fix bug\",\"workDir\":\"/repo\"}");
        when(execution.getExecutionId()).thenReturn("1001");
        when(execution.getAttributes()).thenReturn(Map.of(ExecutionAttributes.SESSION_ID, "42"));
        when(execution.getEventMetaData()).thenReturn(Map.of());

        ToolExecuteResult result = tool.execute(execution);
        assertTrue(result.isSuccess());
        assertTrue(result.getToolOutput().contains("\"runtimeMode\":\"ASYNC\""));
        assertTrue(result.getToolOutput().contains("\"subSessionId\":\"90001\""));
        assertTrue(result.getToolOutput().contains("\"peerKey\":\"gemini\""));
        verify(externalSubmitter).submit(argThat(task ->
                task.rootSessionId().equals(42L)
                        && task.numericSubSessionId().equals(90001L)
                        && task.rootExecutionId().equals(1001L)
                        && task.peer().getPeerKey().equals("gemini")
                        && task.peer().effectivePermissionPolicy() == AcpPeer.PermissionPolicy.ASK_USER));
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
        var result = renderer.renderExternal("2000123456", "antigravity", "Google Antigravity");
        assertTrue(result.isSuccess());
        var json = MAPPER.readTree(result.getToolOutput());
        assertEquals("ASYNC", json.get("runtimeMode").asText());
        assertTrue(json.get("delegated").asBoolean());
        assertEquals("2000123456", json.get("subSessionId").asText());
        assertEquals("antigravity", json.get("peerKey").asText());
        assertEquals("Google Antigravity", json.get("agentName").asText());
        assertFalse(json.has("agentId"), "外部代理回执不得混入本地 agentId");
    }
}
