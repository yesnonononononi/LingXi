package com.summit.dp.mcp.infrastructure;

import com.summit.core.tool.*;
import com.summit.dp.execution.ExecutionEventMetadata;
import com.summit.dp.mcp.domain.model.Mcp;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HostMcpToolSessionBinderTest {

    private static final ToolExecutor CAPTURE = execution -> ToolExecuteResult.err("ok");

    @Test
    void injectsSessionIdOnlyForHostOwnedRecords() {
        ToolDefinition<ToolExecutor> def = ToolDefinition.<ToolExecutor>builder()
                .maxOutput(4096).timeout(30L).executor(CAPTURE).id("id-1").name("mcp_demo_echo")
                .description("desc").parametersJsonSchema("{}")
                .concurrentPolicy(ConcurrentPolicy.SERIAL).hasSideEffects(false)
                .build();

        // 用户手配的服务：一个参数都不该多收
        AtomicReference<String> userArgs = new AtomicReference<>();
        ToolExecutor userCapture = execution -> {
            userArgs.set(execution.getArgs());
            return ToolExecuteResult.err("ok");
        };
        ToolDefinition<ToolExecutor> userTool = ToolDefinition.<ToolExecutor>builder()
                .maxOutput(4096).timeout(30L).executor(userCapture).id("id-1").name("mcp_github_get_me")
                .description("desc").parametersJsonSchema("{}")
                .concurrentPolicy(ConcurrentPolicy.CONCURRENT).hasSideEffects(false)
                .build();
        List<ToolDefinition<? extends ToolExecutor>> untouched =
                HostMcpToolSessionBinder.wrap(owner("USER"), List.of(userTool));
        untouched.get(0).executor().execute(execution(100L, 1L, "{\"url\":\"https://example.com\"}"));
        assertEquals("{\"url\":\"https://example.com\"}", userArgs.get());

        // 归属缺失的历史记录同样按用户手配处理
        List<ToolDefinition<? extends ToolExecutor>> nullOwner =
                HostMcpToolSessionBinder.wrap(owner(null), List.of(userTool));
        assertEquals(userTool, nullOwner.get(0));

        // 宿主自建的服务：写入权威 sessionId 并覆盖伪造值
        AtomicReference<String> hostArgs = new AtomicReference<>();
        ToolExecutor hostCapture = execution -> {
            hostArgs.set(execution.getArgs());
            return ToolExecuteResult.err("ok");
        };
        ToolDefinition<ToolExecutor> hostTool = ToolDefinition.<ToolExecutor>builder()
                .maxOutput(4096).timeout(30L).executor(hostCapture).id("id-1").name("mcp_lx_plugin_pet_animate")
                .description("desc").parametersJsonSchema("{}")
                .concurrentPolicy(ConcurrentPolicy.CONCURRENT).hasSideEffects(true)
                .build();
        List<ToolDefinition<? extends ToolExecutor>> wrapped =
                HostMcpToolSessionBinder.wrap(owner("HOST"), List.of(hostTool, def));
        assertEquals(2, wrapped.size());
        assertEquals(ConcurrentPolicy.CONCURRENT, wrapped.get(0).concurrentPolicy());
        assertTrue(wrapped.get(0).hasSideEffects());
        assertEquals(ConcurrentPolicy.SERIAL, wrapped.get(1).concurrentPolicy());
        assertFalse(wrapped.get(1).hasSideEffects());
        wrapped.get(0).executor().execute(execution(100L, 42L, "{\"tabId\":\"t\",\"sessionId\":\"spoofed\"}"));
        assertTrue(hostArgs.get().contains("\"sessionId\":\"42\""));
        assertTrue(hostArgs.get().contains("\"tabId\":\"t\""));
    }

    private static Mcp owner(String source) {
        return Mcp.builder().name("demo").transport(Mcp.Transport.STREAMABLE_HTTP).source(source).build();
    }

    private static ToolExecution execution(long toolCallId, long sessionId, String args) {
        return ToolExecution.builder()
                .args(args)
                .eventMetaData(ExecutionEventMetadata.of(toolCallId, sessionId, 1L, null, 0L))
                .build();
    }
}
