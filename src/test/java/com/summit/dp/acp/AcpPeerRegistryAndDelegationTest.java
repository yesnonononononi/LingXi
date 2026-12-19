package com.summit.dp.acp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.dp.acp.application.AcpHealthProber;
import com.summit.dp.acp.application.AcpPeerRegistryService;
import com.summit.dp.acp.application.AcpPeerRegistryService.CreatePeerCommand;
import com.summit.dp.acp.application.AcpPeerRegistryService.PeerView;
import com.summit.dp.acp.application.AcpPeerRegistryService.RegisterPeerCommand;
import com.summit.dp.acp.domain.AcpPeerHealth;
import com.summit.dp.acp.infrastructure.JsonAcpPeerRepository;
import com.summit.dp.execution.ExecutionAttributes;
import com.summit.dp.workflow.application.acp.AcpClient;
import com.summit.dp.workflow.application.acp.AcpExternalSessionStore;
import com.summit.dp.workflow.application.acp.ExternalAgentDelegationService;
import com.summit.dp.workflow.infrastructure.tools.sub_agent.CallExternalAgentTool;
import com.summit.dp.workflow.infrastructure.tools.sub_agent.SubAgentToolScope;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.ObjectProvider;

import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class AcpPeerRegistryAndDelegationTest {

    @TempDir
    Path tempDir;

    @Test
    void jsonPersistenceSelfRegistrationBackoffAndSseStreamReuse() {
        Path configFile = tempDir.resolve("acp-peers.json");
        JsonAcpPeerRepository repository = new JsonAcpPeerRepository(configFile.toString());
        AtomicInteger probeCalls = new AtomicInteger(0);
        AcpHealthProber failingProber = peer -> {
            probeCalls.incrementAndGet();
            return "connection refused";
        };
        AcpPeerRegistryService registry = new AcpPeerRegistryService(repository, providerOf(failingProber));

        // 1. 外部自登记立即标为 ONLINE 并落盘到 JSON 文件。
        PeerView registered = registry.register(new RegisterPeerCommand(
                "Claude-Code", "Claude Code", "http://localhost:9101/", "代码助手", null));
        assertEquals("claude-code", registered.peerKey());
        assertEquals(AcpPeerHealth.Status.ONLINE, registered.status());
        assertTrue(configFile.toFile().exists());

        // 2. 重建仓储可从 JSON 读回已登记配置。
        JsonAcpPeerRepository reloaded = new JsonAcpPeerRepository(configFile.toString());
        assertEquals(1, reloaded.findAll().size());
        assertEquals("claude-code", reloaded.findAll().getFirst().getPeerKey());

        // 3. 活跃 SSE 流存在时，定时探活自动跳过（复用 SSE 心跳）。
        registry.onStreamOpened("claude-code");
        registry.scheduledProbeTick();
        assertEquals(0, probeCalls.get());
        registry.onStreamClosed("claude-code");

        // 4. 连续失败 3 次触发指数退避并转为 OFFLINE。
        registry.markFailure("claude-code", "err1");
        assertEquals(AcpPeerHealth.Status.DEGRADED, registry.healthOf("claude-code").status());
        registry.markFailure("claude-code", "err2");
        assertEquals(AcpPeerHealth.Status.DEGRADED, registry.healthOf("claude-code").status());
        registry.markFailure("claude-code", "err3");
        assertEquals(AcpPeerHealth.Status.OFFLINE, registry.healthOf("claude-code").status());
        assertTrue(registry.listDelegatablePeers().isEmpty());
    }

    @Test
    void callExternalAgentToolRequiresOnlinePeerAndReusesRemoteSession() {
        JsonAcpPeerRepository repository = new JsonAcpPeerRepository(tempDir.resolve("peers.json").toString());
        AcpPeerRegistryService registry = new AcpPeerRegistryService(repository, providerOf(peer -> "offline"));
        registry.create(new CreatePeerCommand("codex", "Codex", "http://localhost:9202", "终端助手", null, true));

        AcpClient acpClient = mock(AcpClient.class);
        AcpExternalSessionStore sessionStore = new AcpExternalSessionStore();
        ExternalAgentDelegationService delegationService = new ExternalAgentDelegationService(
                registry, acpClient, sessionStore, new ObjectMapper());
        SubAgentToolScope scope = mock(SubAgentToolScope.class);
        when(scope.resolveRootSessionId(any())).thenReturn(42L);
        CallExternalAgentTool tool = new CallExternalAgentTool(scope, delegationService);

        ToolExecution exec = ToolExecution.builder()
                .args("{\"peerKey\":\"codex\",\"task\":\"检查构建\",\"workDir\":\"/repo\"}")
                .attributes(Map.of(ExecutionAttributes.SESSION_ID, "42"))
                .build();

        // 离线节点拒绝委派。
        ToolExecuteResult offlineResult = tool.execute(exec);
        assertFalse(offlineResult.isSuccess());
        assertTrue(offlineResult.getToolOutput().contains("不在线"));

        // 标为在线后首次委派创建远端会话，二次委派复用同一远端会话。
        registry.markAlive("codex");
        when(acpClient.createSession(any(), eq("/repo"), any())).thenReturn("remote-99");
        when(acpClient.promptAndStream(any(), eq("remote-99"), any(), any()))
                .thenReturn(new AcpClient.PromptOutcome("remote-99", "end_turn", "构建通过", null, 0));

        ToolExecuteResult first = tool.execute(exec);
        ToolExecuteResult second = tool.execute(exec);
        assertTrue(first.isSuccess(), first.getToolOutput());
        assertTrue(second.isSuccess(), second.getToolOutput());
        assertTrue(first.getToolOutput().contains("构建通过"));
        verify(acpClient, times(1)).createSession(any(), eq("/repo"), any());
        verify(acpClient, times(2)).promptAndStream(any(), eq("remote-99"), any(), any());
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<AcpHealthProber> providerOf(AcpHealthProber prober) {
        ObjectProvider<AcpHealthProber> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(prober);
        return provider;
    }
}
