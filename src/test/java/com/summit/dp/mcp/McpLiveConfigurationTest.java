package com.summit.dp.mcp;

import com.summit.core.conf.McpConfig;
import com.summit.core.mcp.McpSession;
import com.summit.core.mcp.McpToolScope;
import com.summit.dp.mcp.application.command.McpCommand;
import com.summit.dp.mcp.application.service.McpConfigAssembler;
import com.summit.dp.mcp.application.service.impl.McpServiceImpl;
import com.summit.dp.mcp.application.service.impl.McpValidator;
import com.summit.dp.mcp.application.vo.McpConnectionStateVO;
import com.summit.dp.mcp.domain.model.Mcp;
import com.summit.dp.mcp.domain.model.McpAuth;
import com.summit.dp.mcp.domain.repository.McpRepository;
import com.summit.dp.mcp.infrastructure.McpManager;
import com.summit.dp.shared.exception.ClientException;
import com.summit.harness.net.mcp.McpSessionFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class McpLiveConfigurationTest {

    private final Map<Long, Mcp> records = new HashMap<>();
    private final McpRepository repository = mock(McpRepository.class);
    private final McpSessionFactory factory = mock(McpSessionFactory.class);
    private final McpConfigAssembler assembler = new McpConfigAssembler();
    private final McpManager manager = new McpManager(repository, assembler, factory,
            NoopAuthorizationGateway.INSTANCE);
    private final McpServiceImpl service = new McpServiceImpl(repository, new McpValidator(repository),
            assembler, manager, NoopAuthorizationGateway.INSTANCE);

    @BeforeEach
    void prepareRepository() {
        doAnswer(invocation -> {
            Mcp model = invocation.getArgument(0);
            records.put(model.getId(), model);
            return null;
        }).when(repository).save(any(Mcp.class));
        doAnswer(invocation -> {
            Mcp model = invocation.getArgument(0);
            records.put(model.getId(), model);
            return null;
        }).when(repository).updateById(any(Mcp.class));
        doAnswer(invocation -> {
            Mcp model = invocation.getArgument(0);
            records.remove(model.getId());
            return null;
        }).when(repository).delete(any(Mcp.class));
        when(repository.findById(anyLong())).thenAnswer(invocation ->
                Optional.ofNullable(records.get(invocation.<Long>getArgument(0))));
        when(repository.findByName(anyString())).thenAnswer(invocation -> records.values().stream()
                .filter(model -> model.getName().equals(invocation.<String>getArgument(0))).findFirst());
        when(repository.findEnabled()).thenAnswer(invocation -> records.values().stream()
                .filter(Mcp::enabled).toList());
    }

    private McpCommand command() {
        McpCommand command = new McpCommand();
        command.setName("test-server");
        command.setTransport("streamable-http");
        command.setUrl("https://example.test/mcp");
        return command;
    }

    /** 配置必须先落库再连接：openSession 被调用时库里必须已经有这条记录。 */
    private McpSession session(String serverName, String toolName) {
        McpSession session = McpSessionFactoryFixture.mockSession(serverName, toolName);
        doAnswer(invocation -> {
            assertFalse(records.isEmpty(), "连接之前配置必须已经保存");
            return session;
        }).when(factory).openSession(any(McpConfig.MCP.class), isNull(), any(), anyString());
        return session;
    }

    @Test
    void addImmediatelyMakesToolAvailableForNextRequestWithoutRestart() {
        McpSession session = session("test-server", "inspect");
        manager.connect();
        service.add(command());

        Mcp saved = records.values().iterator().next();
        assertNotNull(saved.getId());
        try (McpToolScope scope = manager.openScope(service.currentConfig())) {
            assertNotNull(scope.getTool("mcp_test-server_inspect"));
        }
        verify(repository).save(saved);
        verify(session).tools();
        manager.close();
    }

    @Test
    void updateDisableEnableAndDeleteSynchronizePool() {
        McpSession original = session("test-server", "original");
        service.add(command());
        Long id = records.keySet().iterator().next();

        McpSession replacement = session("renamed", "replacement");
        McpCommand update = new McpCommand();
        update.setId(id);
        update.setName("renamed");
        update.setUrl("https://changed.test/mcp");
        service.update(update);
        verify(original).close();
        try (McpToolScope scope = manager.openScope(service.currentConfig())) {
            assertNull(scope.getTool("mcp_test-server_original"));
            assertNotNull(scope.getTool("mcp_renamed_replacement"));
            assertEquals(List.of("renamed"), scope.serverNames());
        }

        McpCommand disable = new McpCommand();
        disable.setId(id);
        disable.setStatus(Mcp.STATUS_DISABLED);
        service.update(disable);
        assertNull(service.currentConfig());
        verify(replacement).close();

        McpSession enabled = session("renamed", "enabled");
        McpCommand enable = new McpCommand();
        enable.setId(id);
        enable.setStatus(Mcp.STATUS_ENABLED);
        service.update(enable);
        try (McpToolScope scope = manager.openScope(service.currentConfig())) {
            assertNotNull(scope.getTool("mcp_renamed_enabled"));
        }
        McpConfig beforeDeletion = service.currentConfig();
        service.delById(id);
        assertTrue(records.isEmpty());
        assertTrue(manager.openScope(beforeDeletion).isEmpty());
        verify(enabled).close();
    }

    @Test
    void connectionFailureReportsPersistedConfigurationAndCanBeRetriedBySaving() {
        when(factory.openSession(any(McpConfig.MCP.class), isNull(), any(), anyString()))
                .thenThrow(new IllegalStateException("unreachable"));
        ClientException failure = assertThrows(ClientException.class, () -> service.add(command()));
        assertTrue(failure.getMessage().contains("配置已保存"));
        assertEquals(1, records.size());
        assertTrue(manager.openScope(service.currentConfig()).isEmpty());

        session("test-server", "recovered");
        McpCommand retry = new McpCommand();
        retry.setId(records.keySet().iterator().next());
        service.update(retry);
        try (McpToolScope scope = manager.openScope(service.currentConfig())) {
            assertNotNull(scope.getTool("mcp_test-server_recovered"));
        }
        manager.close();
    }

    /**
     * oauth 模式尚未授权时，保存配置必须成功：连不上是事实，但保存不该被连接结果推翻。
     *
     * <p>握手必然 401，异常会把「已保存」报成失败，前端表单不关、列表不刷新，
     * 而「去授权」按钮只在状态为 {@code AUTHORIZATION_REQUIRED} 时才出现。</p>
     */
    @Test
    void oauthConfigurationIsSavedWithoutAttemptingAnUnauthorizedConnection() {
        McpCommand command = command();
        command.setAuth(new McpAuth(McpAuth.MODE_OAUTH, null, List.of(), null));

        assertDoesNotThrow(() -> service.add(command));

        assertEquals(1, records.size());
        verify(factory, never()).openSession(any(), any(), any(), anyString());
        assertEquals(McpConnectionStateVO.AUTHORIZATION_REQUIRED,
                manager.resolveState(records.keySet().iterator().next()).state());
        manager.close();
    }

    @Test
    void persistenceFailureDoesNotAttemptConnection() {
        doThrow(new IllegalStateException("save failed")).when(repository).save(any(Mcp.class));
        assertThrows(IllegalStateException.class, () -> service.add(command()));
        verifyNoInteractions(factory);
        assertTrue(records.isEmpty());
    }
}
