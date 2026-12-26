package com.summit.lx.workflow.api.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.anno.Tool;
import com.summit.core.anno.type.ObjectValue;
import com.summit.core.anno.type.OptionalBoolean;
import com.summit.core.anno.type.ToolProperty;
import com.summit.core.anno.type.Value;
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
import org.springframework.aop.support.AopUtils;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 外部 ACP 团队指挥者的本机回环 HTTP MCP 回调端点（单 POST JSON-RPC 2.0）。
 *
 * <p>仅允许本机回环地址（{@code 127.0.0.1} / {@code ::1}）并携带由 {@link ExternalTeamMcpRegistry}
 * 签发的会话级随机 Bearer 令牌访问。所有工具的 JSON Schema 直接从 {@link Tool} / {@link ToolProperty}
 * 注解元数据派生，消除手抄 schema 漂移；调用执行直接委托给现有的 4 个团队协调 {@link ToolExecutor}。</p>
 */
@Slf4j
@RestController
@RequestMapping(ExternalTeamMcpRegistry.ENDPOINT_PATH)
public class ExternalTeamMcpController {

    private static final String DEFAULT_PROTOCOL_VERSION = "2025-03-26";
    private static final Set<String> LOOPBACK_ADDRESSES = Set.of("127.0.0.1", "::1", "0:0:0:0:0:0:0:1");

    private final ExternalTeamMcpRegistry registry;
    private final ObjectMapper objectMapper;
    private final Map<String, ToolExecutor> tools;
    private final List<Map<String, Object>> toolDescriptors;

    public ExternalTeamMcpController(ExternalTeamMcpRegistry registry,
                                     ObjectMapper objectMapper,
                                     CallSubAgentTool callSubAgentTool,
                                     SendMailToAgentTool sendMailToAgentTool,
                                     PeekTeammateStateTool peekTeammateStateTool,
                                     TerminateSubAgentTool terminateSubAgentTool) {
        this.registry = registry;
        this.objectMapper = objectMapper;
        Map<String, ToolExecutor> ordered = new LinkedHashMap<>();
        ordered.put(ToolCatalog.CALL_SUB_AGENT, callSubAgentTool);
        ordered.put(ToolCatalog.SEND_MAIL_TO_AGENT, sendMailToAgentTool);
        ordered.put(ToolCatalog.PEEK_TEAMMATE_STATE, peekTeammateStateTool);
        ordered.put(ToolCatalog.TERMINATE_SUB_AGENT, terminateSubAgentTool);
        this.tools = Map.copyOf(ordered);
        this.toolDescriptors = ordered.entrySet().stream()
                .map(entry -> deriveToolDescriptor(entry.getKey(), entry.getValue()))
                .toList();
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
            case "tools/list" -> ResponseEntity.ok(jsonRpcResult(id, Map.of("tools", toolDescriptors)));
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

        // 根执行契约：只写 SESSION_ID，严禁写 ROOT_SESSION_ID（SubAgentToolScope#isSubExecution 按该键判队员）。
        Map<String, Object> attributes = new LinkedHashMap<>();
        attributes.put(ExecutionAttributes.SESSION_ID, String.valueOf(binding.rootSessionId()));
        attributes.put(ExecutionAttributes.TEAM_ID, String.valueOf(binding.teamId()));
        attributes.put(ExecutionAttributes.AGENT_ID, String.valueOf(binding.commanderAgentId()));
        AgentPermissionMode mode = binding.permissionMode() != null
                ? binding.permissionMode()
                : AgentPermissionMode.DELEGATED_APPROVAL;
        attributes.put(AgentPermissionMode.ATTRIBUTE_KEY, mode.name());

        Map<String, Object> eventMeta = ExecutionEventMetadata.of(
                binding.rootSessionId(), binding.rootSessionId(), binding.turnId(), null, binding.historyRevision());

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

    /** 从工具实现类的 {@link Tool} 注解派生标准 MCP 工具描述符，保证与后端参数校验严格同源。 */
    private static Map<String, Object> deriveToolDescriptor(String fallbackName, ToolExecutor executor) {
        Class<?> targetClass = AopUtils.getTargetClass(executor);
        Tool annotation = targetClass.getAnnotation(Tool.class);
        if (annotation == null) {
            throw new IllegalStateException("团队工具缺少 @Tool 注解: " + targetClass.getName());
        }
        String name = annotation.name().isBlank() ? fallbackName : annotation.name();
        String description = annotation.description() == null ? "" : annotation.description().trim();
        Map<String, Object> inputSchema = deriveObjectSchema(annotation.parameters());
        return Map.of("name", name, "description", description, "inputSchema", inputSchema);
    }

    private static Map<String, Object> deriveObjectSchema(ObjectValue objectValue) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        Map<String, Object> properties = new LinkedHashMap<>();
        for (ToolProperty prop : objectValue.properties()) {
            Value value = prop.value();
            Map<String, Object> propSchema = new LinkedHashMap<>();
            propSchema.put("type", value.type().name().toLowerCase(Locale.ROOT));
            if (value.description() != null && !value.description().isBlank()) {
                propSchema.put("description", value.description());
            }
            properties.put(prop.key(), propSchema);
        }
        schema.put("properties", properties);
        if (objectValue.required().length > 0) {
            schema.put("required", List.of(objectValue.required()));
        }
        if (objectValue.additionalProperties() == OptionalBoolean.FALSE) {
            schema.put("additionalProperties", false);
        } else if (objectValue.additionalProperties() == OptionalBoolean.TRUE) {
            schema.put("additionalProperties", true);
        }
        return schema;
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
