package com.summit.lx.mcp.server;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 后端内置 HTTP MCP 服务的业务提供方契约。
 *
 * <p>每个需要由后端对外（通常仅限本机回环）暴露的内置 MCP 服务只需实现本接口，
 * 协议分发、鉴权解析、JSON-RPC 2.0 封包与诊断日志统一由 {@link McpHttpProtocolHandler} 承担。</p>
 *
 * @param <C> 鉴权通过后还原出的业务执行上下文类型
 */
public interface McpServerProvider<C> {

    /** MCP {@code initialize} 握手返回的 {@code serverInfo} 元信息。 */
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
}
