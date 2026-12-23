package com.summit.lx.mcp.infrastructure;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.summit.core.tool.ToolDefinition;
import com.summit.core.tool.ToolExecutor;
import com.summit.lx.execution.ExecutionEventMetadata;
import com.summit.lx.mcp.domain.model.Mcp;
import lombok.extern.slf4j.Slf4j;

import java.util.List;

/**
 * 为宿主自建的 MCP 服务（内置浏览器、插件 MCP 网关）注入当前对话 {@code sessionId}。
 *
 * <p>判据是记录归属 {@link Mcp#hostOwned()} 而不是服务名：宿主自建的服务会越来越多，
 * 按名字逐个匹配等于每加一个服务就要回头改一次判断；而用户手配的服务不该凭空收到额外参数，
 * 那会让它们的入参 schema 校验直接失败。</p>
 */
@Slf4j
final class HostMcpToolSessionBinder {

    private static final ObjectMapper JSON_MAPPER = new ObjectMapper();

    private HostMcpToolSessionBinder() {
    }

    static List<ToolDefinition<? extends ToolExecutor>> wrap(
            Mcp owner, List<ToolDefinition<? extends ToolExecutor>> tools) {
        if (owner == null || !owner.hostOwned() || tools == null || tools.isEmpty()) {
            return tools;
        }
        return tools.stream().map(HostMcpToolSessionBinder::wrapTool).toList();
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
        return ToolDefinition.builder()
                .maxOutput(def.maxOutput())
                .timeout(def.timeout())
                .executor(wrapped)
                .id(def.id())
                .name(def.name())
                .argumentsContract(def.argumentsContract())
                .description(def.description())
                .parametersJsonSchema(def.parametersJsonSchema())
                .concurrentPolicy(def.concurrentPolicy())
                .hasSideEffects(def.hasSideEffects())
                .outputTruncation(def.outputTruncation())
                .build();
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
        } catch (Exception failure) {
            log.warn("宿主 MCP 工具入参不是合法 JSON 对象，未能注入 sessionId，按原入参继续: error={}",
                    failure.toString());
            return rawArgs;
        }
    }
}
