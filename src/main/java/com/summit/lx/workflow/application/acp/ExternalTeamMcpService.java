package com.summit.lx.workflow.application.acp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.tool.ToolDefinition;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.core.tool.ToolRegistry;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.execution.ExecutionEventMetadata;
import com.summit.lx.mcp.infrastructure.server.McpServerProvider;
import com.summit.lx.shared.model.AgentPermissionMode;
import com.summit.lx.tools.application.port.ToolCatalog;
import com.summit.lx.workflow.application.acp.ExternalTeamMcpRegistry.TeamMcpBinding;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * 外部 ACP 团队指挥者的回调 MCP 服务实现。
 *
 * <p>基于 {@link McpServerProvider} 接入后端通用 MCP 服务基座，按需从框架 {@link ToolRegistry}
 * 读取 4 个白名单团队协调工具的定义与执行器，保证对外 Schema 与模型请求及参数契约严格同源。</p>
 *
 * <p>工具定义由框架 {@code ToolRegister}（{@code ApplicationRunner}、{@code @Order(-1000)}）在启动阶段入表，
 * 本服务在请求期才读取注册表，因此“团队工具是否已注册”的缺失检查落在首个 {@code tools/list} 或
 * {@code tools/call} 请求，而不是阻塞应用启动；白名单外的工具名一律按 JSON-RPC {@code -32602} 拒绝。</p>
 */
@Slf4j
@Service
public class ExternalTeamMcpService implements McpServerProvider<TeamMcpBinding> {

    private static final ServerInfo SERVER_INFO = new ServerInfo("lingxi-team-mcp", "1.0.0");

    private static final List<String> TEAM_TOOL_NAMES = List.of(
            ToolCatalog.CALL_SUB_AGENT,
            ToolCatalog.SEND_MAIL_TO_AGENT,
            ToolCatalog.PEEK_TEAMMATE_STATE,
            ToolCatalog.TERMINATE_SUB_AGENT
    );
    private static final Set<String> TEAM_TOOL_NAME_SET = Set.copyOf(TEAM_TOOL_NAMES);

    private final ExternalTeamMcpRegistry registry;
    private final ToolRegistry toolRegistry;
    private final ObjectMapper objectMapper;

    public ExternalTeamMcpService(ExternalTeamMcpRegistry registry,
                                  ToolRegistry toolRegistry,
                                  ObjectMapper objectMapper) {
        this.registry = registry;
        this.toolRegistry = toolRegistry;
        this.objectMapper = objectMapper;
    }

    @Override
    public ServerInfo serverInfo() {
        return SERVER_INFO;
    }

    @Override
    public Optional<TeamMcpBinding> authenticate(String bearerToken) {
        return registry.resolve(bearerToken);
    }

    @Override
    public List<Map<String, Object>> listTools(TeamMcpBinding context) {
        // 注解工具由 ApplicationRunner（@Order(-1000)）在启动阶段入表，此处按需从 ToolRegistry 读取。
        return TEAM_TOOL_NAMES.stream()
                .map(this::requireRegisteredTool)
                .map(definition -> McpServerProvider.toToolDescriptor(definition, objectMapper))
                .toList();
    }

    @Override
    public ToolCallOutcome callTool(TeamMcpBinding binding, String toolName, JsonNode arguments) {
        if (!TEAM_TOOL_NAME_SET.contains(toolName)) {
            return ToolCallOutcome.invalidParams("Unknown team tool: " + toolName);
        }
        ToolDefinition<?> definition = toolRegistry.getTool(toolName);
        if (definition == null) {
            return ToolCallOutcome.invalidParams("Team tool not registered: " + toolName);
        }
        String argsJson;
        try {
            argsJson = arguments == null || arguments.isNull()
                    ? "{}"
                    : objectMapper.writeValueAsString(arguments);
        } catch (Exception e) {
            return ToolCallOutcome.invalidParams("Invalid tool arguments: " + e.getMessage());
        }
        // 与模型链路同一判据：声明给外部指挥者的 Schema 必须和服务端对参数的裁定一致。
        List<String> violations = definition.argumentViolations(argsJson);
        if (!violations.isEmpty()) {
            return ToolCallOutcome.invalidParams(String.join("; ", violations));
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
            ToolExecuteResult result = definition.executor().execute(execution);
            String text = result.getToolOutput() == null ? "" : result.getToolOutput();
            return result.isSuccess() ? ToolCallOutcome.success(text) : ToolCallOutcome.toolError(text);
        } catch (RuntimeException e) {
            log.warn("外部 ACP 指挥者调用团队工具异常: tool={}, rootSessionId={}, error={}",
                    toolName, binding.rootSessionId(), e.toString());
            return ToolCallOutcome.toolError(e.getMessage() != null ? e.getMessage() : e.toString());
        }
    }

    /** 请求期从注册表取定义；缺失将直接失败（首个请求可见），不在启动期额外造门禁。 */
    private ToolDefinition<?> requireRegisteredTool(String toolName) {
        ToolDefinition<?> definition = toolRegistry.getTool(toolName);
        if (definition == null) {
            throw new IllegalStateException("ToolRegistry 缺少团队 MCP 所需工具: " + toolName);
        }
        return definition;
    }
}
