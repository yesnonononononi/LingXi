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
import com.summit.lx.workflow.application.acp.ExternalTeamMcpRegistry.TeamMcpBinding;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 外部 ACP 协作根会话的回调 MCP 服务实现。
 *
 * <p>基于 {@link McpServerProvider} 接入后端通用 MCP 服务基座，按令牌绑定的
 * {@link ExternalTeamMcpRegistry.CollaborationScope} 动态暴露对应工具白名单（团队指挥者 4 工具 /
 * 通用委派 2 工具），并按需从框架 {@link ToolRegistry} 读取工具定义与执行器。</p>
 */
@Slf4j
@Service
public class ExternalTeamMcpService implements McpServerProvider<TeamMcpBinding> {

    private static final ServerInfo SERVER_INFO = new ServerInfo("lingxi-collab-mcp", "1.0.0");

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
        return context.scope().allowedTools().stream()
                .map(this::requireRegisteredTool)
                .map(definition -> McpServerProvider.toToolDescriptor(definition, objectMapper))
                .toList();
    }

    @Override
    public ToolCallOutcome callTool(TeamMcpBinding binding, String toolName, JsonNode arguments) {
        if (!binding.scope().allows(toolName)) {
            return ToolCallOutcome.invalidParams("Tool not allowed in current collaboration scope: " + toolName);
        }
        ToolDefinition<?> definition = toolRegistry.getTool(toolName);
        if (definition == null) {
            return ToolCallOutcome.invalidParams("Collaboration tool not registered: " + toolName);
        }
        String argsJson;
        try {
            argsJson = arguments == null || arguments.isNull()
                    ? "{}"
                    : objectMapper.writeValueAsString(arguments);
        } catch (Exception e) {
            return ToolCallOutcome.invalidParams("Invalid tool arguments: " + e.getMessage());
        }
        // 与模型链路同一判据：声明给外部代理的 Schema 必须和服务端对参数的裁定一致。
        List<String> violations = definition.argumentViolations(argsJson);
        if (!violations.isEmpty()) {
            return ToolCallOutcome.invalidParams(String.join("; ", violations));
        }

        // 根执行契约：只写 SESSION_ID，严禁写 ROOT_SESSION_ID（SubAgentToolScope#isSubExecution 按该键判队员）。
        Map<String, Object> attributes = new LinkedHashMap<>();
        attributes.put(ExecutionAttributes.SESSION_ID, String.valueOf(binding.rootSessionId()));
        if (binding.teamId() != null) {
            attributes.put(ExecutionAttributes.TEAM_ID, String.valueOf(binding.teamId()));
        }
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
            log.warn("外部 ACP 协作调用工具异常: tool={}, scope={}, rootSessionId={}, error={}",
                    toolName, binding.scope(), binding.rootSessionId(), e.toString());
            return ToolCallOutcome.toolError(e.getMessage() != null ? e.getMessage() : e.toString());
        }
    }

    private ToolDefinition<?> requireRegisteredTool(String toolName) {
        ToolDefinition<?> definition = toolRegistry.getTool(toolName);
        if (definition == null) {
            throw new IllegalStateException("ToolRegistry 缺少协作 MCP 所需工具: " + toolName);
        }
        return definition;
    }
}
