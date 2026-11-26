package com.summit.dp.mcp.infrastructure;

import com.summit.core.tool.ConcurrentPolicy;
import com.summit.core.tool.ToolDefinition;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.core.tool.ToolExecutor;
import com.summit.dp.execution.ExecutionEventMetadata;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BuiltinBrowserToolSessionBinderTest {

    @Test
    void injectsAuthoritativeSessionIdOnlyForBuiltinBrowserServer() {
        AtomicReference<String> capturedArgs = new AtomicReference<>();
        ToolExecutor capture = execution -> {
            capturedArgs.set(execution.getArgs());
            return ToolExecuteResult.err("ok");
        };
        ToolDefinition<ToolExecutor> def = new ToolDefinition<>(
                4096, 30L, capture, "id-1", "mcp_lingxi-browser_browser_screenshot",
                "desc", "{}", ConcurrentPolicy.READ_ONLY);

        // 非内置浏览器服务保持原样不包装
        List<ToolDefinition<? extends ToolExecutor>> other = BuiltinBrowserToolSessionBinder.wrap("github", List.of(def));
        ToolExecution otherExec = ToolExecution.builder()
                .args("{\"url\":\"https://example.com\"}")
                .eventMetaData(ExecutionEventMetadata.of(100L, 100L, 1L, null, 0L))
                .build();
        other.get(0).executor().execute(otherExec);
        assertEquals("{\"url\":\"https://example.com\"}", capturedArgs.get());

        // 内置浏览器服务自动写入权威 sessionId 并覆盖伪造值
        List<ToolDefinition<? extends ToolExecutor>> browser = BuiltinBrowserToolSessionBinder.wrap("lingxi-browser", List.of(def));
        ToolExecution browserExec = ToolExecution.builder()
                .args("{\"tabId\":\"tab-1\",\"sessionId\":\"spoofed\"}")
                .eventMetaData(ExecutionEventMetadata.of(100L, 42L, 1L, null, 0L))
                .build();
        browser.get(0).executor().execute(browserExec);
        assertTrue(capturedArgs.get().contains("\"sessionId\":\"42\""));
        assertTrue(capturedArgs.get().contains("\"tabId\":\"tab-1\""));
    }
}
