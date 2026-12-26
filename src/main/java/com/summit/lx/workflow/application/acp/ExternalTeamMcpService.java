package com.summit.lx.workflow.application.acp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.core.tool.ToolExecutor;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.execution.ExecutionEventMetadata;
import com.summit.lx.mcp.server.McpServerProvider;
import com.summit.lx.mcp.server.McpToolSchemaDeriver;
import com.summit.lx.shared.model.AgentPermissionMode;
import com.summit.lx.tools.application.port.ToolCatalog;
import com.summit.lx.workflow.application.acp.ExternalTeamMcpRegistry.TeamMcpBinding;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.CallSubAgentTool;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.PeekTeammateStateTool;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.TerminateSubAgentTool;
import com.summit.lx.workflow.infrastructure.tools.sub_agent.communication.SendMailToAgentTool;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 外部 ACP 团队指挥者的回调 MCP 服务实现。
 *
 * <p>基于 {@link McpServerProvider} 接入后端通用 MCP 服务基座，自身仅负责：
 * 令牌上下文解析、从 4 个团队协调工具注解派生描述符，以及按根执行契约委托执行工具。</p>
 */
@Slf4j
@Service
public class ExternalTeamMcpService implements McpServerProvider<TeamMcpBinding> {

    private static final ServerInfo SERVER_INFO = new ServerInfo("lingxi-team-mcp", "1.0.0");

    private final ExternalTeamMcpRegistry registry;
    private final ObjectMapper objectMapper;
    private final Map<String, ToolExecutor> tools;
    private final List<Map<String, Object>> toolDescriptors;

    public ExternalTeamMcpService(ExternalTeamMcpRegistry registry,
                                  ObjectMapper objectMapper,
                                  List<ToolExecutor> allTools) {
        this.registry = registry;
        this.objectMapper = objectMapper;
        Map<String, ToolExecutor> ordered = selectTeamTools(allTools);
        this.tools = Map.copyOf(ordered);
        this.toolDescriptors = ordered.entrySet().stream()
                .map(entry -> McpToolSchemaDeriver.deriveToolDescriptor(entry.getKey(), entry.getValue()))
                .toList();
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
        return toolDescriptors;
    }

    @Override
    public ToolCallOutcome callTool(TeamMcpBinding binding, String toolName, JsonNode arguments) {
        ToolExecutor executor = tools.get(toolName);
        if (executor == null) {
            return ToolCallOutcome.invalidParams("Unknown team tool: " + toolName);
        }
        String argsJson;
        try {
            argsJson = arguments == null || arguments.isNull()
                    ? "{}"
                    : objectMapper.writeValueAsString(arguments);
        } catch (Exception e) {
            return ToolCallOutcome.invalidParams("Invalid tool arguments: " + e.getMessage());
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
            return result.isSuccess() ? ToolCallOutcome.success(text) : ToolCallOutcome.toolError(text);
        } catch (RuntimeException e) {
            log.warn("外部 ACP 指挥者调用团队工具异常: tool={}, rootSessionId={}, error={}",
                    toolName, binding.rootSessionId(), e.toString());
            return ToolCallOutcome.toolError(e.getMessage() != null ? e.getMessage() : e.toString());
        }
    }

    private static Map<String, ToolExecutor> selectTeamTools(List<ToolExecutor> allTools) {
        CallSubAgentTool callTool = findRequiredTool(allTools, CallSubAgentTool.class);
        SendMailToAgentTool mailTool = findRequiredTool(allTools, SendMailToAgentTool.class);
        PeekTeammateStateTool peekTool = findRequiredTool(allTools, PeekTeammateStateTool.class);
        TerminateSubAgentTool terminateTool = findRequiredTool(allTools, TerminateSubAgentTool.class);
        Map<String, ToolExecutor> ordered = new LinkedHashMap<>();
        ordered.put(ToolCatalog.CALL_SUB_AGENT, callTool);
        ordered.put(ToolCatalog.SEND_MAIL_TO_AGENT, mailTool);
        ordered.put(ToolCatalog.PEEK_TEAMMATE_STATE, peekTool);
        ordered.put(ToolCatalog.TERMINATE_SUB_AGENT, terminateTool);
        return ordered;
    }

    private static <T extends ToolExecutor> T findRequiredTool(List<ToolExecutor> allTools, Class<T> type) {
        if (allTools != null) {
            for (ToolExecutor candidate : allTools) {
                if (type.isInstance(candidate)) {
                    return type.cast(candidate);
                }
            }
        }
        throw new IllegalStateException("缺少团队 MCP 所需工具 Bean: " + type.getSimpleName());
    }
}
