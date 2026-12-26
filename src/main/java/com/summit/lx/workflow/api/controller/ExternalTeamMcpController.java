package com.summit.lx.workflow.api.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.core.tool.ToolExecutor;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.execution.ExecutionEventMetadata;
import com.summit.lx.shared.model.AgentPermissionMode;
import com.summit.lx.tools.application.port.ToolCatalog;
import com.summit.lx.workflow.application.acp.ExternalTeamMcpRegistry;
import com.summit.lx.workflow.application.acp.ExternalTeamMcpRegistry.TeamMcpBinding;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.CallSubAgentTool;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.PeekTeammateStateTool;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.TerminateSubAgentTool;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.communication.SendMailToAgentTool;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 外部 ACP 团队指挥者的本机回环 HTTP MCP 回调端点（Streamable HTTP JSON-RPC 2.0）。
 *
 * <p>仅允许本机回环地址（{@code 127.0.0.1} / {@code ::1}）并携带由 {@link ExternalTeamMcpRegistry}
 * 签发的会话级随机 Bearer 令牌访问。所有工具调用直接委托给现有的 4 个团队协调 {@link ToolExecutor}，
 * 复用全部成员校验、权限门禁、子会话路由与事件流投影逻辑。</p>
 */
@Slf4j
@RestController
@RequestMapping(ExternalTeamMcpController.ENDPOINT_PATH)
public class ExternalTeamMcpController {

    public static final String ENDPOINT_PATH = "/internal/acp-team-mcp";
    private static final String DEFAULT_PROTOCOL_VERSION = "2025-03-26";
    private static final Set<String> LOOPBACK_ADDRESSES = Set.of("127.0.0.1", "::1", "0:0:0:0:0:0:0:1");

    private final ExternalTeamMcpRegistry registry;
    private final ObjectMapper objectMapper;
    private final Map<String, ToolExecutor> tools;

    public ExternalTeamMcpController(ExternalTeamMcpRegistry registry,
                                     ObjectMapper objectMapper,
                                     CallSubAgentTool callSubAgentTool,
                                     SendMailToAgentTool sendMailToAgentTool,
                                     PeekTeammateStateTool peekTeammateStateTool,
                                     TerminateSubAgentTool terminateSubAgentTool) {
        this.registry = registry;
        this.objectMapper = objectMapper;
        this.tools = Map.of(
                ToolCatalog.CALL_SUB_AGENT, callSubAgentTool,
                ToolCatalog.SEND_MAIL_TO_AGENT, sendMailToAgentTool,
                ToolCatalog.PEEK_TEAMMATE_STATE, peekTeammateStateTool,
                ToolCatalog.TERMINATE_SUB_AGENT, terminateSubAgentTool
        );
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Object> handleJsonRpc(HttpServletRequest request, @RequestBody(required = false) JsonNode body) {
        if (!isLoopback(request.getRemoteAddr())) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("error", "Loopback access only"));
        }
        String token = extractBearerToken(request.getHeader("Authorization"));
        TeamMcpBinding binding = registry.resolve(token).orElse(null);
        if (binding == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "Invalid or expired team MCP token"));
        }
        if (body == null || !body.isObject()) {
            return ResponseEntity.badRequest().body(jsonRpcError(null, -32600, "Invalid JSON-RPC request"));
        }

        String method = body.path("method").asText("");
        JsonNode idNode = body.get("id");
        boolean isNotification = idNode == null || idNode.isNull();
        if (isNotification) {
            return ResponseEntity.accepted().build();
        }
        Object id = toIdObject(idNode);

        return switch (method) {
            case "initialize" -> ResponseEntity.ok(jsonRpcResult(id, buildInitializeResult(body.path("params"))));
            case "ping" -> ResponseEntity.ok(jsonRpcResult(id, Map.of()));
            case "tools/list" -> ResponseEntity.ok(jsonRpcResult(id, Map.of("tools", buildToolDescriptors())));
            case "tools/call" -> ResponseEntity.ok(handleToolCall(id, body.path("params"), binding));
            default -> ResponseEntity.ok(jsonRpcError(id, -32601, "Method not found: " + method));
        };
    }

    private Map<String, Object> buildInitializeResult(JsonNode params) {
        String version = params != null && params.hasNonNull("protocolVersion")
                ? params.get("protocolVersion").asText(DEFAULT_PROTOCOL_VERSION)
                : DEFAULT_PROTOCOL_VERSION;
        return Map.of(
                "protocolVersion", version,
                "capabilities", Map.of("tools", Map.of()),
                "serverInfo", Map.of("name", "lingxi-team-mcp", "version", "1.0.0")
        );
    }

    private Map<String, Object> handleToolCall(Object id, JsonNode params, TeamMcpBinding binding) {
        if (params == null || !params.isObject()) {
            return jsonRpcError(id, -32602, "Missing params for tools/call");
        }
        String toolName = params.path("name").asText("").trim();
        ToolExecutor executor = tools.get(toolName);
        if (executor == null) {
            return jsonRpcError(id, -32602, "Unknown team tool: " + toolName);
        }
        JsonNode argsNode = params.get("arguments");
        String argsJson;
        try {
            argsJson = argsNode == null || argsNode.isNull()
                    ? "{}"
                    : objectMapper.writeValueAsString(argsNode);
        } catch (Exception e) {
            return jsonRpcError(id, -32602, "Invalid tool arguments: " + e.getMessage());
        }

        Map<String, Object> attributes = new LinkedHashMap<>();
        attributes.put(ExecutionAttributes.SESSION_ID, String.valueOf(binding.rootSessionId()));
        attributes.put(ExecutionAttributes.ROOT_SESSION_ID, String.valueOf(binding.rootSessionId()));
        attributes.put(ExecutionAttributes.TEAM_ID, String.valueOf(binding.teamId()));
        attributes.put(ExecutionAttributes.AGENT_ID, String.valueOf(binding.commanderAgentId()));
        if (binding.cwd() != null && !binding.cwd().isBlank()) {
            attributes.put("workDir", binding.cwd());
        }
        AgentPermissionMode mode = binding.permissionMode() != null
                ? binding.permissionMode()
                : AgentPermissionMode.DELEGATED_APPROVAL;
        attributes.put(AgentPermissionMode.ATTRIBUTE_KEY, mode.name());

        Map<String, Object> eventMeta = ExecutionEventMetadata.of(
                binding.rootSessionId(), binding.rootSessionId(), binding.turnId(), null, 1L);

        ToolExecution execution = ToolExecution.builder()
                .id("acp-mcp-" + UUID.randomUUID())
                .executionId(binding.executionId())
                .turnId(binding.turnId() == null ? null : String.valueOf(binding.turnId()))
                .args(argsJson)
                .attributes(attributes)
                .eventMetaData(eventMeta)
                .build();

        try {
            ToolExecuteResult result = executor.execute(execution);
            String text = result.getToolOutput() == null ? "" : result.getToolOutput();
            return jsonRpcResult(id, Map.of(
                    "content", List.of(Map.of("type", "text", "text", text)),
                    "isError", !result.isSuccess()
            ));
        } catch (RuntimeException e) {
            log.warn("外部 ACP 指挥者调用团队工具异常: tool={}, rootSessionId={}, error={}",
                    toolName, binding.rootSessionId(), e.toString());
            return jsonRpcResult(id, Map.of(
                    "content", List.of(Map.of("type", "text", "text",
                            e.getMessage() != null ? e.getMessage() : e.toString())),
                    "isError", true
            ));
        }
    }

    private List<Map<String, Object>> buildToolDescriptors() {
        return List.of(
                toolDescriptor(
                        ToolCatalog.CALL_SUB_AGENT,
                        "Delegate one well-scoped task to a team member by agentId (runs asynchronously in its own sub-session and returns a receipt with subSessionId).",
                        Map.of(
                                "type", "object",
                                "properties", Map.of(
                                        "agentId", Map.of("type", "integer", "description", "Target teammate agentId from the team roster."),
                                        "task", Map.of("type", "string", "description", "Concrete, self-contained task description."),
                                        "prompt", Map.of("type", "string", "description", "Additional context, constraints, and expected delivery format."),
                                        "workDir", Map.of("type", "string", "description", "Workspace directory path."),
                                        "agentName", Map.of("type", "string", "description", "Target teammate name."),
                                        "newSession", Map.of("type", "boolean", "description", "Start a fresh parallel sub-session instead of reusing the latest one.")
                                ),
                                "required", List.of("agentId", "task"),
                                "additionalProperties", false
                        )),
                toolDescriptor(
                        ToolCatalog.SEND_MAIL_TO_AGENT,
                        "Send supplemental requirements, constraints, or notices to a teammate sub-session by subSessionId.",
                        Map.of(
                                "type", "object",
                                "properties", Map.of(
                                        "subSessionId", Map.of("type", "string", "description", "Target teammate subSessionId from call_sub_agent receipt or incoming mail."),
                                        "subject", Map.of("type", "string", "description", "Short email subject."),
                                        "content", Map.of("type", "string", "description", "Email body with concrete details.")
                                ),
                                "required", List.of("subSessionId", "subject", "content"),
                                "additionalProperties", false
                        )),
                toolDescriptor(
                        ToolCatalog.PEEK_TEAMMATE_STATE,
                        "Read-only inspection of a teammate sub-session's current status and recent output without waking or delegating.",
                        Map.of(
                                "type", "object",
                                "properties", Map.of(
                                        "subSessionId", Map.of("type", "string", "description", "Teammate subSessionId from call_sub_agent receipt.")
                                ),
                                "required", List.of("subSessionId"),
                                "additionalProperties", false
                        )),
                toolDescriptor(
                        ToolCatalog.TERMINATE_SUB_AGENT,
                        "Stop one running teammate sub-session addressed by subSessionId.",
                        Map.of(
                                "type", "object",
                                "properties", Map.of(
                                        "subSessionId", Map.of("type", "string", "description", "Teammate subSessionId to terminate.")
                                ),
                                "required", List.of("subSessionId"),
                                "additionalProperties", false
                        ))
        );
    }

    private static Map<String, Object> toolDescriptor(String name, String description, Map<String, Object> inputSchema) {
        return Map.of("name", name, "description", description, "inputSchema", inputSchema);
    }

    private static Map<String, Object> jsonRpcResult(Object id, Object result) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("jsonrpc", "2.0");
        map.put("id", id);
        map.put("result", result);
        return map;
    }

    private static Map<String, Object> jsonRpcError(Object id, int code, String message) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("jsonrpc", "2.0");
        map.put("id", id);
        map.put("error", Map.of("code", code, "message", message));
        return map;
    }

    private static Object toIdObject(JsonNode idNode) {
        if (idNode.isIntegralNumber()) {
            return idNode.longValue();
        }
        return idNode.asText();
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
