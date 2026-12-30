package com.summit.lx.mcp.api.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.lx.mcp.application.port.McpServerProvider;
import com.summit.lx.mcp.application.port.McpServerProvider.ServerInfo;
import com.summit.lx.mcp.application.port.McpServerProvider.ToolCallOutcome;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * 后端内置 HTTP MCP 服务的通用协议基座。
 *
 * <p>统一承载回环地址校验、Bearer 令牌提取与鉴权、JSON-RPC 2.0 报文校验与方法分发
 * （兼容 MCP {@code 2026-07-28} 无状态 {@code server/discover} 与旧版 {@code initialize} 版本协商、
 * {@code ping}、{@code tools/list}、{@code tools/call}、通知 {@code 202}），以及截断诊断日志。</p>
 *
 * <p>协议响应使用独立 {@link ObjectMapper} 直接序列化为 JSON 字符串返回，
 * 避免宿主应用面向浏览器的全局 {@code Long -> String} 序列化器篡改 JSON-RPC 数值型 {@code id} 与 {@code ttlMs}。</p>
 */
@Slf4j
@Component
public class McpHttpProtocolHandler {

    private static final String STATELESS_PROTOCOL_VERSION = "2026-07-28";
    private static final String DEFAULT_STATEFUL_VERSION = "2025-03-26";
    /** 旧版有状态握手版本：{@code initialize} 只在这些版本里协商。 */
    private static final List<String> STATEFUL_PROTOCOL_VERSIONS = List.of(
            "2025-11-25", "2025-06-18", DEFAULT_STATEFUL_VERSION);
    private static final Set<String> SUPPORTED_STATEFUL_VERSIONS = Set.copyOf(STATEFUL_PROTOCOL_VERSIONS);
    /** 对外声明的受支持版本清单，由无状态版本与有状态版本拼接派生，避免两份清单各自漂移。 */
    private static final List<String> SUPPORTED_PROTOCOL_VERSIONS = Stream.concat(
            Stream.of(STATELESS_PROTOCOL_VERSION), STATEFUL_PROTOCOL_VERSIONS.stream()).toList();
    private static final Set<String> KNOWN_NOTIFICATIONS = Set.of(
            "notifications/initialized", "notifications/cancelled");
    private static final int DISCOVERY_TTL_MS = 60_000;
    private static final String DISCOVERY_CACHE_SCOPE = "private";
    private static final int MAX_LOG_BODY_LENGTH = 512;
    private static final Set<String> LOOPBACK_ADDRESSES = Set.of("127.0.0.1", "::1", "0:0:0:0:0:0:0:1");

    /** 协议专用 ObjectMapper：保持标准 JSON 数值类型，不受全局 Long->String 配置影响。 */
    private final ObjectMapper protocolMapper = new ObjectMapper();

    /** 处理 HTTP POST JSON-RPC 2.0 请求。 */
    public <C> ResponseEntity<String> handlePost(HttpServletRequest request,
                                                 JsonNode body,
                                                 McpServerProvider<C> provider) {
        long startNanos = System.nanoTime();
        String serverName = provider.serverInfo().name();
        String accept = headerOrNone(request, "Accept");
        String protocolHeader = headerOrNone(request, "MCP-Protocol-Version");
        String sessionHeader = headerOrNone(request, "Mcp-Session-Id");
        String method = body != null && body.isObject() ? body.path("method").asText("") : "<non-object>";
        JsonNode idNode = body != null && body.isObject() ? body.get("id") : null;
        String idText = idNode == null || idNode.isNull() ? "<notification>" : idNode.toString();

        log.debug("[MCP-Server] 收到 POST 请求: server={}, path={}, remote={}, rpcMethod={}, id={}, Accept={}, MCP-Protocol-Version={}, Mcp-Session-Id={}",
                serverName, request.getRequestURI(), request.getRemoteAddr(), method, idText,
                accept, protocolHeader, sessionHeader);

        if (provider.loopbackOnly() && !isLoopback(request.getRemoteAddr())) {
            log.warn("[MCP-Server] 拒绝非回环访问: server={}, remote={}", serverName, request.getRemoteAddr());
            return jsonResponse(HttpStatus.FORBIDDEN, Map.of("error", "Loopback access only"), false);
        }
        String token = extractBearerToken(request.getHeader("Authorization"));
        C context = provider.authenticate(token).orElse(null);
        if (context == null) {
            log.warn("[MCP-Server] 鉴权失败: server={}, hasBearer={}", serverName, token != null);
            return jsonResponse(HttpStatus.UNAUTHORIZED, Map.of("error", "Invalid or expired MCP token"), false);
        }
        if (body == null || !body.isObject()) {
            Map<String, Object> err = jsonRpcError(null, -32600, "Invalid JSON-RPC request");
            String errJson = serialize(err);
            logResponse(serverName, method, idText, HttpStatus.BAD_REQUEST, startNanos, errJson);
            return rawJsonResponse(HttpStatus.BAD_REQUEST, errJson, false);
        }

        boolean isNotification = idNode == null || idNode.isNull();
        if (isNotification) {
            if (!KNOWN_NOTIFICATIONS.contains(method)) {
                log.warn("[MCP-Server] 收到未支持的无 id 通知，已忽略: server={}, rpcMethod={}", serverName, method);
            }
            logResponse(serverName, method, idText, HttpStatus.ACCEPTED, startNanos, "<empty>");
            return ResponseEntity.accepted().build();
        }
        // initialize 属旧版有状态握手：即使请求头声明了 2026-07-28，响应也不回写无状态协议头，
        // 否则响应头（2026-07-28）会与协商出的有状态版本自相矛盾。
        boolean stateless2026 = isStateless2026(request, body, method) && !"initialize".equals(method);

        Map<String, Object> responseBody = switch (method) {
            case "server/discover" -> jsonRpcResult(idNode, buildDiscoverResult(provider.serverInfo()));
            case "initialize" -> jsonRpcResult(idNode, buildInitializeResult(body.path("params"), provider.serverInfo()));
            case "ping" -> jsonRpcResult(idNode, stateless2026 ? Map.of("resultType", "complete") : Map.of());
            case "tools/list" -> jsonRpcResult(idNode, buildToolsListResult(provider.listTools(context), stateless2026));
            case "tools/call" -> handleToolCall(idNode, body.path("params"), context, provider, stateless2026);
            default -> jsonRpcError(idNode, -32601, "Method not found: " + method);
        };

        String responseJson = serialize(responseBody);
        logResponse(serverName, method, idText, HttpStatus.OK, startNanos, responseJson);
        return rawJsonResponse(HttpStatus.OK, responseJson, stateless2026);
    }

    /** 显式拒绝暂未支持的 HTTP 方法（如 GET / DELETE），返回 405 与 {@code Allow: POST}。 */
    public ResponseEntity<String> handleUnsupported(HttpServletRequest request, McpServerProvider<?> provider) {
        log.debug("[MCP-Server] 收到未实现 HTTP 方法: server={}, httpMethod={}, path={}, remote={}, Accept={}, MCP-Protocol-Version={}, Mcp-Session-Id={}, hasAuth={}",
                provider.serverInfo().name(), request.getMethod(), request.getRequestURI(), request.getRemoteAddr(),
                headerOrNone(request, "Accept"), headerOrNone(request, "MCP-Protocol-Version"),
                headerOrNone(request, "Mcp-Session-Id"), request.getHeader("Authorization") != null);
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED)
                .header(HttpHeaders.ALLOW, HttpMethod.POST.name())
                .contentType(MediaType.APPLICATION_JSON)
                .body(serialize(Map.of("error", "Method not allowed: " + request.getMethod())));
    }

    private Map<String, Object> buildDiscoverResult(ServerInfo info) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("resultType", "complete");
        result.put("supportedVersions", SUPPORTED_PROTOCOL_VERSIONS);
        result.put("capabilities", Map.of("tools", Map.of()));
        result.put("_meta", Map.of(
                "io.modelcontextprotocol/serverInfo",
                Map.of("name", info.name(), "version", info.version())
        ));
        result.put("ttlMs", DISCOVERY_TTL_MS);
        result.put("cacheScope", DISCOVERY_CACHE_SCOPE);
        return result;
    }

    private Map<String, Object> buildToolsListResult(List<Map<String, Object>> tools, boolean stateless2026) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (stateless2026) {
            result.put("resultType", "complete");
            result.put("ttlMs", DISCOVERY_TTL_MS);
            result.put("cacheScope", DISCOVERY_CACHE_SCOPE);
        }
        result.put("tools", tools);
        return result;
    }

    private Map<String, Object> buildInitializeResult(JsonNode params, ServerInfo info) {
        String requested = params != null && params.hasNonNull("protocolVersion")
                ? params.get("protocolVersion").asText("")
                : "";
        String negotiated = SUPPORTED_STATEFUL_VERSIONS.contains(requested)
                ? requested
                : DEFAULT_STATEFUL_VERSION;
        return Map.of(
                "protocolVersion", negotiated,
                "capabilities", Map.of("tools", Map.of()),
                "serverInfo", Map.of("name", info.name(), "version", info.version())
        );
    }

    private <C> Map<String, Object> handleToolCall(JsonNode idNode,
                                                   JsonNode params,
                                                   C context,
                                                   McpServerProvider<C> provider,
                                                   boolean stateless2026) {
        if (params == null || !params.isObject()) {
            return jsonRpcError(idNode, -32602, "Missing params for tools/call");
        }
        String toolName = params.path("name").asText("").trim();
        ToolCallOutcome outcome = provider.callTool(context, toolName, params.get("arguments"));
        if (outcome.invalidParams()) {
            return jsonRpcError(idNode, -32602, outcome.text());
        }
        Map<String, Object> result = new LinkedHashMap<>();
        if (stateless2026) {
            result.put("resultType", "complete");
        }
        result.put("content", List.of(Map.of("type", "text", "text", outcome.text())));
        result.put("isError", outcome.isError());
        return jsonRpcResult(idNode, result);
    }

    private ResponseEntity<String> jsonResponse(HttpStatus status, Object body, boolean stateless2026) {
        return rawJsonResponse(status, serialize(body), stateless2026);
    }

    private ResponseEntity<String> rawJsonResponse(HttpStatus status, String json, boolean stateless2026) {
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_JSON);
        if (stateless2026) {
            builder.header("MCP-Protocol-Version", STATELESS_PROTOCOL_VERSION);
        }
        return builder.body(json);
    }

    private void logResponse(String serverName, String method, String idText,
                             HttpStatus status, long startNanos, String bodyText) {
        if (!log.isDebugEnabled()) {
            return;
        }
        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
        log.debug("[MCP-Server] 返回响应: server={}, rpcMethod={}, id={}, status={}, elapsedMs={}, body={}",
                serverName, method, idText, status.value(), elapsedMs, truncateForLog(bodyText));
    }

    private static String truncateForLog(String text) {
        if (text == null || text.length() <= MAX_LOG_BODY_LENGTH) {
            return text;
        }
        return text.substring(0, MAX_LOG_BODY_LENGTH) + "...(truncated, len=" + text.length() + ")";
    }

    private String serialize(Object body) {
        try {
            return protocolMapper.writeValueAsString(body);
        } catch (Exception e) {
            throw new IllegalStateException("MCP 响应序列化失败", e);
        }
    }

    private static boolean isStateless2026(HttpServletRequest request, JsonNode body, String method) {
        if ("server/discover".equals(method)) {
            return true;
        }
        String headerVersion = request.getHeader("MCP-Protocol-Version");
        if (STATELESS_PROTOCOL_VERSION.equals(headerVersion)) {
            return true;
        }
        String metaVersion = body.path("params").path("_meta")
                .path("io.modelcontextprotocol/protocolVersion").asText("");
        return STATELESS_PROTOCOL_VERSION.equals(metaVersion);
    }

    private static String headerOrNone(HttpServletRequest request, String name) {
        String value = request.getHeader(name);
        return value == null || value.isBlank() ? "<none>" : value;
    }

    private static Map<String, Object> jsonRpcResult(JsonNode idNode, Object result) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("jsonrpc", "2.0");
        map.put("id", idNode);
        map.put("result", result);
        return map;
    }

    private static Map<String, Object> jsonRpcError(JsonNode idNode, int code, String message) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("jsonrpc", "2.0");
        map.put("id", idNode);
        map.put("error", Map.of("code", code, "message", message));
        return map;
    }

    private static boolean isLoopback(String remoteAddr) {
        return remoteAddr != null && LOOPBACK_ADDRESSES.contains(remoteAddr.trim());
    }

    private static String extractBearerToken(String authorization) {
        if (authorization == null) {
            return null;
        }
        String trimmed = authorization.trim();
        if (trimmed.length() > 7 && trimmed.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return trimmed.substring(7).trim();
        }
        return null;
    }
}
