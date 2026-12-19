package com.summit.dp.acp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.dp.acp.application.AcpHealthProber;
import com.summit.dp.acp.application.AcpPeerHealthTracker;
import com.summit.dp.acp.application.AcpPeerRegistryService;
import com.summit.dp.acp.application.AcpPeerRegistryService.CreatePeerCommand;
import com.summit.dp.acp.application.AcpPeerRegistryService.PeerView;
import com.summit.dp.acp.application.AcpPeerRegistryService.RegisterPeerCommand;
import com.summit.dp.acp.domain.AcpPeerHealth;
import com.summit.dp.acp.infrastructure.JsonAcpPeerRepository;
import com.summit.dp.execution.ExecutionAttributes;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.workflow.application.acp.AcpClient;
import com.summit.dp.workflow.application.acp.AcpExternalSessionStore;
import com.summit.dp.workflow.application.acp.ExternalAgentDelegationService;
import com.summit.dp.workflow.infrastructure.tools.sub_agent.CallSubAgentTool;
import com.summit.dp.workflow.infrastructure.tools.sub_agent.SubAgentToolScope;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class AcpPeerRegistryAndDelegationTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @TempDir
    Path tempDir;

    private JsonAcpPeerRepository repository(String fileName) {
        return new JsonAcpPeerRepository(tempDir.resolve(fileName).toString());
    }

    @Test
    void selfRegistrationPersistsAndIsOnlineOnlyAfterRealProbe() {
        Path configFile = tempDir.resolve("acp-peers.json");
        JsonAcpPeerRepository repository = new JsonAcpPeerRepository(configFile.toString());
        AcpPeerRegistryService registry = new AcpPeerRegistryService(
                repository, peer -> null, new AcpPeerHealthTracker());
        try {
            PeerView registered = registry.register(new RegisterPeerCommand(
                    "Claude-Code", "Claude Code", "http://localhost:9101/", "代码助手", null));
            assertEquals("claude-code", registered.peerKey());
            assertEquals("http://localhost:9101", registered.baseUrl());
            assertEquals(AcpPeerHealth.Status.ONLINE, registered.status());
            assertTrue(configFile.toFile().exists());

            JsonAcpPeerRepository reloaded = new JsonAcpPeerRepository(configFile.toString());
            assertEquals(1, reloaded.findAll().size());
            assertEquals("claude-code", reloaded.findAll().getFirst().getPeerKey());
        } finally {
            registry.shutdown();
        }
    }

    @Test
    void selfRegistrationProbeFailureStaysOutOfDelegationPool() {
        AcpPeerRegistryService registry = new AcpPeerRegistryService(
                repository("acp-peers.json"), peer -> "connection refused", new AcpPeerHealthTracker());
        try {
            PeerView registered = registry.register(new RegisterPeerCommand(
                    "codex", "Codex", "http://localhost:9202", "终端助手", null));
            assertEquals(AcpPeerHealth.Status.DEGRADED, registered.status());
            assertTrue(registry.listDelegatablePeers().isEmpty());
            assertThrows(ClientException.class, () -> registry.requireDelegatable("codex"));
        } finally {
            registry.shutdown();
        }
    }

    @Test
    void selfRegistrationCannotOverwriteManualPeer() {
        AcpHealthProber prober = peer -> null;
        AcpPeerRegistryService registry = new AcpPeerRegistryService(
                repository("acp-peers.json"), prober, new AcpPeerHealthTracker());
        try {
            registry.create(new CreatePeerCommand("codex", "Codex", "http://localhost:9202", "手动登记", null, true));
            ClientException error = assertThrows(ClientException.class, () ->
                    registry.register(new RegisterPeerCommand("other", "Other", "http://localhost:9202/", null, null)));
            assertTrue(error.getMessage().contains("手动登记"));
        } finally {
            registry.shutdown();
        }
    }

    @Test
    void dueProbesSkipWhileStreamActiveAndBackoffOfflinesPeer() {
        AtomicInteger probeCalls = new AtomicInteger();
        AcpHealthProber prober = peer -> {
            probeCalls.incrementAndGet();
            return null;
        };
        AcpPeerHealthTracker tracker = new AcpPeerHealthTracker();
        AcpPeerRegistryService registry = new AcpPeerRegistryService(repository("acp-peers.json"), prober, tracker);
        try {
            registry.create(new CreatePeerCommand("codex", "Codex", "http://localhost:9202", null, null, true));
            assertEquals(1, probeCalls.get());

            tracker.onStreamOpened("codex");
            registry.probeDuePeers();
            assertEquals(1, probeCalls.get(), "活跃 SSE 流存续期间应跳过空闲探活");
            tracker.onStreamClosed("codex");

            tracker.markFailure("codex", "err1");
            tracker.markFailure("codex", "err2");
            assertEquals(AcpPeerHealth.Status.DEGRADED, registry.healthOf("codex").status());
            tracker.markFailure("codex", "err3");
            assertEquals(AcpPeerHealth.Status.OFFLINE, registry.healthOf("codex").status());
            assertTrue(registry.listDelegatablePeers().isEmpty());
        } finally {
            registry.shutdown();
        }
    }

    @Test
    void delegationReusesRemoteSessionAutoRejectsInteractionAndRetriesLostSession() {
        AcpPeerHealthTracker tracker = new AcpPeerHealthTracker();
        AcpPeerRegistryService registry = new AcpPeerRegistryService(
                repository("peers.json"), peer -> null, tracker);
        try {
            registry.create(new CreatePeerCommand("codex", "Codex", "http://localhost:9202", "终端助手", null, true));
            AcpClient acpClient = mock(AcpClient.class);
            AcpExternalSessionStore sessionStore = new AcpExternalSessionStore();
            ExternalAgentDelegationService delegation = new ExternalAgentDelegationService(
                    registry, acpClient, sessionStore, MAPPER);
            CallSubAgentTool tool = new CallSubAgentTool(
                    MAPPER, null, null, null, null, null, rootScope(), null, null, delegation);

            ToolExecuteResult conflict = tool.execute(exec("{\"agentId\":1,\"peerKey\":\"codex\",\"task\":\"冲突测试\"}"));
            assertFalse(conflict.isSuccess());
            assertTrue(conflict.getToolOutput().contains("不能同时指定"));

            ToolExecution delegateExec = exec("{\"peerKey\":\"codex\",\"task\":\"检查构建\",\"workDir\":\"/repo\"}");
            when(acpClient.createSession(any(), eq("/repo"), any())).thenReturn("remote-99");
            when(acpClient.promptAndStream(any(), eq("remote-99"), any(), any())).thenAnswer(invocation -> {
                invocation.<java.util.function.Consumer<com.summit.dp.acp.contract.AcpEvent>>getArgument(3)
                        .accept(new com.summit.dp.acp.contract.AcpEvent.PermissionRequest(
                                "int-1", "call-1", "执行命令", null));
                return new AcpClient.PromptOutcome("remote-99", "end_turn", "构建通过", null, 1, false);
            });

            ToolExecuteResult first = tool.execute(delegateExec);
            assertTrue(first.isSuccess(), first.getToolOutput());
            assertTrue(first.getToolOutput().contains("构建通过"));
            verify(acpClient).respondInteraction(any(), eq("remote-99"), eq("int-1"), eq("reject"), any());

            // 二次委派复用同一远端会话，并自动拒绝远端再次发起的交互请求。
            ToolExecuteResult second = tool.execute(delegateExec);
            assertTrue(second.isSuccess(), second.getToolOutput());
            verify(acpClient, times(1)).createSession(any(), eq("/repo"), any());
            verify(acpClient, times(2)).promptAndStream(any(), eq("remote-99"), any(), any());

            // 远端会话失效（404）时重建绑定并重试一次。
            sessionStore.clear(42L, "codex");
            when(acpClient.createSession(any(), eq("/repo"), any())).thenReturn("remote-100");
            when(acpClient.promptAndStream(any(), eq("remote-100"), any(), any()))
                    .thenReturn(new AcpClient.PromptOutcome("remote-100", "end_turn", "重建成功", null, 0, false));
            ToolExecuteResult third = tool.execute(delegateExec);
            assertTrue(third.isSuccess(), third.getToolOutput());
            verify(acpClient, times(2)).createSession(any(), eq("/repo"), any());
        } finally {
            registry.shutdown();
        }
    }

    private SubAgentToolScope rootScope() {
        SubAgentToolScope scope = mock(SubAgentToolScope.class);
        when(scope.resolveRootSessionId(any())).thenReturn(42L);
        return scope;
    }

    private ToolExecution exec(String args) {
        return ToolExecution.builder()
                .args(args)
                .attributes(Map.of(ExecutionAttributes.SESSION_ID, "42"))
                .build();
    }
}
