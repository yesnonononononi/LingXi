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
import com.summit.dp.workflow.infrastructure.tools.sub_agent.CallSubAgentTool;
import com.summit.dp.workflow.infrastructure.tools.sub_agent.SubAgentToolScope;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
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
                Map.of(), "Google 编码代理", "ASK_USER", true));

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
                Map.of(), "Codex CLI", "AUTO_APPROVE", true));

        assertEquals(1, registry.listDelegatablePeers().size());
        registry.toggleEnabled(created.id(), false);

        assertTrue(registry.listDelegatablePeers().isEmpty());
        verify(acpClient).closePeerSessions("codex");
        assertThrows(ClientException.class, () -> registry.requireDelegatable("codex"));
    }

    @Test
    void callSubAgentToolDelegatesToExternalStdioAcpPeer() {
        AcpClient acpClient = mock(AcpClient.class);
        when(acpClient.prompt(any())).thenReturn(
                new AcpClient.PromptOutcome("remote-sess-1", "end_turn", "patch applied", null, 1));

        AcpPeerRegistryService registry = new AcpPeerRegistryService(repository("acp-peers.json"), acpClient);
        registry.create(new SavePeerCommand(
                "gemini", "Gemini CLI", "gemini", List.of("--experimental-acp"),
                Map.of(), "Gemini 编码代理", "ASK_USER", true));

        ExternalAgentDelegationService delegationService =
                new ExternalAgentDelegationService(registry, acpClient, MAPPER);

        SubAgentToolScope scope = mock(SubAgentToolScope.class);
        when(scope.resolveRootSessionId(any())).thenReturn(42L);
        CallSubAgentTool tool = new CallSubAgentTool(
                MAPPER, null, null, null, null, null, scope, null, null, delegationService);

        ToolExecution execution = mock(ToolExecution.class);
        when(execution.getArgs()).thenReturn("{\"peerKey\":\"gemini\",\"task\":\"fix bug\",\"workDir\":\"/repo\"}");
        when(execution.getExecutionId()).thenReturn("1001");
        when(execution.getAttributes()).thenReturn(Map.of(ExecutionAttributes.SESSION_ID, "42"));

        ToolExecuteResult result = tool.execute(execution);
        assertTrue(result.isSuccess());
        assertTrue(result.getToolOutput().contains("\"source\":\"external_acp\""));
        assertTrue(result.getToolOutput().contains("patch applied"));
        verify(acpClient).prompt(argThat(cmd ->
                cmd.rootSessionId().equals(42L)
                        && cmd.executionId().equals(1001L)
                        && cmd.peer().getPeerKey().equals("gemini")
                        && cmd.peer().effectivePermissionPolicy() == AcpPeer.PermissionPolicy.ASK_USER));
    }
}
