package com.summit.dp.devicecontrol;

import com.fasterxml.jackson.databind.JsonNode;
import com.summit.ddd.application.vo.Result;
import com.summit.dp.devicecontrol.DeviceMcpToolCatalog.ToolCallOutput;
import com.summit.dp.devicecontrol.DeviceProtocol.OnlineDeviceInfo;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 手机控机 Streamable HTTP MCP 服务端入口与在线状态查询接口。
 *
 * <p>遵循无状态 MCP Streamable HTTP（JSON-RPC 2.0 over HTTP POST），由 {@code RemoteAuthFilter}
 * 统一鉴权；客户端在配对凭证有效期内直接通过 {@code /a/mcp/device} 调用。</p>
 */
@RestController
public class DeviceMcpController {

    private static final String DEFAULT_PROTOCOL_VERSION = "2025-03-26";
    private static final String SERVER_NAME = "lingxi-device-mcp";
    private static final String SERVER_VERSION = "1.0.0";

    private final DeviceMcpToolCatalog catalog;
    private final DeviceConnectionRegistry registry;

    public DeviceMcpController(DeviceMcpToolCatalog catalog, DeviceConnectionRegistry registry) {
        this.catalog = catalog;
        this.registry = registry;
    }

    /**
     * 查询当前在线设备列表。
     */
    @GetMapping("/a/device/online")
    public Result<List<OnlineDeviceInfo>> listOnlineDevices() {
        return Result.success(registry.listDevices());
    }

    /**
     * 无状态 Streamable HTTP MCP JSON-RPC 2.0 主入口。
     */
    @PostMapping("/a/mcp/device")
    public ResponseEntity<?> handleMcp(@RequestBody(required = false) JsonNode request) {
        if (request == null || !request.isObject()) {
            return ResponseEntity.badRequest()
                    .body(jsonRpcError(null, -32600, "无效的 JSON-RPC 请求体"));
        }

        // JSON-RPC Notification 不含 id，规范要求返回 202 Accepted 空响应。
        if (!request.has("id") || request.get("id").isNull()) {
            return ResponseEntity.accepted().build();
        }

        JsonNode idNode = request.get("id");
        String method = request.path("method").asText("");
        JsonNode params = request.get("params");

        return switch (method) {
            case "initialize" -> ResponseEntity.ok(jsonRpcResult(idNode, buildInitializeResult(params)));
            case "ping" -> ResponseEntity.ok(jsonRpcResult(idNode, Map.of()));
            case "tools/list" -> ResponseEntity.ok(
                    jsonRpcResult(idNode, Map.of("tools", catalog.toolDefinitions())));
            case "tools/call" -> ResponseEntity.ok(handleToolsCall(idNode, params));
            default -> ResponseEntity.ok(jsonRpcError(idNode, -32601, "不支持的方法: " + method));
        };
    }

    /**
     * 无状态服务端不开启独立 SSE 下行流，按 MCP Streamable HTTP 规范返回 405。
     */
    @GetMapping("/a/mcp/device")
    public ResponseEntity<Void> rejectMcpSse() {
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED).build();
    }

    /**
     * 无状态会话结束确认。
     */
    @DeleteMapping("/a/mcp/device")
    public ResponseEntity<Void> closeMcpSession() {
        return ResponseEntity.noContent().build();
    }

    private Map<String, Object> handleToolsCall(JsonNode idNode, JsonNode params) {
        if (params == null || !params.isObject()) {
            return jsonRpcError(idNode, -32602, "tools/call 缺少 params 对象");
        }
        String name = params.path("name").asText("");
        if (name.isBlank()) {
            return jsonRpcError(idNode, -32602, "tools/call 缺少工具名 name");
        }
        Map<String, Object> arguments = extractArguments(params.get("arguments"));
        ToolCallOutput output = catalog.callTool(name, arguments);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("content", output.content());
        result.put("isError", output.isError());
        return jsonRpcResult(idNode, result);
    }

    private Map<String, Object> buildInitializeResult(JsonNode params) {
        String clientVersion = params != null ? params.path("protocolVersion").asText("") : "";
        String protocolVersion = clientVersion.isBlank() ? DEFAULT_PROTOCOL_VERSION : clientVersion;

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("protocolVersion", protocolVersion);
        result.put("capabilities", Map.of("tools", Map.of("listChanged", false)));
        result.put("serverInfo", Map.of("name", SERVER_NAME, "version", SERVER_VERSION));
        return result;
    }

    private Map<String, Object> extractArguments(JsonNode argNode) {
        if (argNode == null || !argNode.isObject()) {
            return Map.of();
        }
        Map<String, Object> result = new LinkedHashMap<>();
        for (var entry : argNode.properties()) {
            result.put(entry.getKey(), unwrapJson(entry.getValue()));
        }
        return result;
    }

    private Object unwrapJson(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isTextual()) {
            return node.asText();
        }
        if (node.isBoolean()) {
            return node.asBoolean();
        }
        if (node.isIntegralNumber()) {
            return node.asLong();
        }
        if (node.isFloatingPointNumber()) {
            return node.asDouble();
        }
        return node;
    }

    private Map<String, Object> jsonRpcResult(JsonNode idNode, Object result) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("jsonrpc", "2.0");
        body.put("id", idNode);
        body.put("result", result);
        return body;
    }

    private Map<String, Object> jsonRpcError(JsonNode idNode, int code, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("jsonrpc", "2.0");
        body.put("id", idNode);
        body.put("error", Map.of("code", code, "message", message));
        return body;
    }
}
