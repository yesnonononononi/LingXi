package com.summit.dp.mcp.infrastructure;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.summit.core.tool.ToolDefinition;
import com.summit.core.tool.ToolExecutor;
import com.summit.dp.execution.ExecutionEventMetadata;

import java.util.List;

/**
 * 为内置浏览器 MCP 工具注入当前对话 {@code sessionId}，避免多会话并发时串用标签页。
 */
final class BuiltinBrowserToolSessionBinder {

    private static final String BUILTIN_BROWSER_SERVER = "lingxi-browser";
    private static final ObjectMapper JSON_MAPPER = new ObjectMapper();

    private BuiltinBrowserToolSessionBinder() {
    }

    static List<ToolDefinition<? extends ToolExecutor>> wrap(
            String serverName, List<ToolDefinition<? extends ToolExecutor>> tools) {
        if (!BUILTIN_BROWSER_SERVER.equals(serverName) || tools == null || tools.isEmpty()) {
            return tools;
        }
        return tools.stream().map(BuiltinBrowserToolSessionBinder::wrapTool).toList();
    }

    private static ToolDefinition<? extends ToolExecutor> wrapTool(ToolDefinition<? extends ToolExecutor> def) {
        ToolExecutor delegate = def.executor();
        ToolExecutor wrapped = toolExecution -> {
            Long sessionId = ExecutionEventMetadata.sessionId(toolExecution.getEventMetaData());
            if (sessionId != null) {
                toolExecution.setArgs(injectSessionId(toolExecution.getArgs(), String.valueOf(sessionId)));
            }
            return delegate.execute(toolExecution);
        };
        return new ToolDefinition<>(def.maxOutput(), def.timeout(), wrapped, def.id(),
                def.name(), def.description(), def.parametersJsonSchema(), def.concurrentPolicy());
    }

    private static String injectSessionId(String rawArgs, String sessionId) {
        try {
            ObjectNode obj;
            if (rawArgs == null || rawArgs.isBlank()) {
                obj = JSON_MAPPER.createObjectNode();
            } else {
                JsonNode parsed = JSON_MAPPER.readTree(rawArgs);
                obj = parsed instanceof ObjectNode objectNode ? objectNode : JSON_MAPPER.createObjectNode();
            }
            obj.put("sessionId", sessionId);
            return JSON_MAPPER.writeValueAsString(obj);
        } catch (Exception ignored) {
            return rawArgs;
        }
    }
}
