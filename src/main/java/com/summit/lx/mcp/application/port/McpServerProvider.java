package com.summit.lx.mcp.application.port;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.tool.ToolDefinition;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 后端内置 HTTP MCP 服务的业务提供方契约。
 *
 * <p>每个需要由后端对外（通常仅限本机回环）暴露的内置 MCP 服务只需实现本接口，
 * HTTP 路由由 {@code com.summit.lx.mcp.api.server.AbstractMcpHttpController} 统一承接，
 * 协议分发、鉴权解析、JSON-RPC 2.0 封包与诊断日志统一由 {@code McpHttpProtocolHandler} 承担。</p>
 *
 * @param <C> 鉴权通过后还原出的业务执行上下文类型
 */
public interface McpServerProvider<C> {

    /** MCP 握手与发现返回的 {@code serverInfo} 元信息。 */
    record ServerInfo(String name, String version) {
    }

    /**
     * 工具调用执行结果。
     *
     * @param text          返回给客户端的文本内容（或参数错误描述）
     * @param isError       业务执行失败标记（对应 MCP {@code isError}）
     * @param invalidParams 是否为 JSON-RPC {@code -32602} 参数非法（如未知工具或入参序列化失败）
     */
    record ToolCallOutcome(String text, boolean isError, boolean invalidParams) {

        public static ToolCallOutcome success(String text) {
            return new ToolCallOutcome(text == null ? "" : text, false, false);
        }

        public static ToolCallOutcome toolError(String text) {
            return new ToolCallOutcome(text == null ? "" : text, true, false);
        }

        public static ToolCallOutcome invalidParams(String message) {
            return new ToolCallOutcome(message == null ? "Invalid params" : message, true, true);
        }
    }

    /** 返回当前 MCP 服务的名称与版本。 */
    ServerInfo serverInfo();

    /** 是否强制仅允许本机回环地址访问，默认开启。 */
    default boolean loopbackOnly() {
        return true;
    }

    /** 根据 Bearer 令牌解析并校验调用上下文，返回空表示未授权。 */
    Optional<C> authenticate(String bearerToken);

    /** 返回 {@code tools/list} 暴露的标准 MCP 工具描述符列表。 */
    List<Map<String, Object>> listTools(C context);

    /** 执行 {@code tools/call} 指定的工具并返回结果。 */
    ToolCallOutcome callTool(C context, String toolName, JsonNode arguments);

    /**
     * 将框架 {@link ToolDefinition} 转为标准 MCP {@code tools/list} 条目，
     * 直接复用框架已生成的 {@code parametersJsonSchema}，保证与模型请求及参数契约严格同源。
     */
    static Map<String, Object> toToolDescriptor(ToolDefinition<?> definition, ObjectMapper mapper) {
        String description = definition.description() == null ? "" : definition.description().trim();
        JsonNode inputSchema;
        try {
            String rawSchema = definition.parametersJsonSchema();
            // 空 Schema 兜底只对显式注册的 ToolDefinition 有意义：它们不经注解工厂与启动期
            // ToolDefinitionSchemaGate，注解工具始终携带框架生成的完整 Schema。
            inputSchema = rawSchema == null || rawSchema.isBlank()
                    ? mapper.createObjectNode().put("type", "object")
                    : mapper.readTree(rawSchema);
        } catch (Exception e) {
            throw new IllegalStateException("工具参数 Schema 解析失败: " + definition.name(), e);
        }
        return Map.of(
                "name", definition.name(),
                "description", description,
                "inputSchema", inputSchema
        );
    }
}
