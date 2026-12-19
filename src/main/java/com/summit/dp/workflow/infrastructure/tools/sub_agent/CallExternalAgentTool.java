package com.summit.dp.workflow.infrastructure.tools.sub_agent;

import com.summit.core.anno.Tool;
import com.summit.core.anno.type.ObjectValue;
import com.summit.core.anno.type.OptionalBoolean;
import com.summit.core.anno.type.ToolProperty;
import com.summit.core.anno.type.Value;
import com.summit.core.anno.type.ValueType;
import com.summit.core.tool.ConcurrentPolicy;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.dp.tools.application.port.ToolCatalog;
import com.summit.dp.workflow.application.acp.ExternalAgentDelegationService;
import com.summit.dp.workflow.infrastructure.tools.arguments.CallExternalAgentToolArgument;
import org.springframework.stereotype.Component;

/**
 * 外部 ACP Agent 委派工具：复用 {@link AbstractAgentDelegationTool} 的公共解析与校验链，
 * 仅允许向登记册中已启用且在线的外部 Agent 发起委派，结果直接落主会话工具消息（零表结构改动）。
 */
@Component
@Tool(
    id = ToolCatalog.CALL_EXTERNAL_AGENT,
    name = ToolCatalog.CALL_EXTERNAL_AGENT,
    executor = CallExternalAgentTool.class,
    description = """
        Delegate a well-scoped task to a registered online external ACP agent.
        Only call peers that are registered and online in the user's external connections list.
        Repeated calls to the same peerKey within the same session automatically continue the remote session context.
        """,
    parameters = @ObjectValue(
        properties = {
            @ToolProperty(key = "peerKey", value = @Value(
                type = ValueType.STRING,
                description = "Registered external ACP agent peerKey (e.g. claude-code, codex).")),
            @ToolProperty(key = "task", value = @Value(
                type = ValueType.STRING,
                description = "A concrete, self-contained task for the external agent.")),
            @ToolProperty(key = "prompt", value = @Value(
                type = ValueType.STRING,
                description = "Additional context, constraints, and expected output format.")),
            @ToolProperty(key = "workDir", value = @Value(
                type = ValueType.STRING,
                description = "Working directory path to pass to the external agent."))
        },
        required = {"peerKey", "task"},
        additionalProperties = OptionalBoolean.FALSE),
    concurrentPolicy = ConcurrentPolicy.CONCURRENT,
    hasSideEffects = true,
    maxOutput = 40_000,
    timeout = 600_000L)
public class CallExternalAgentTool extends AbstractAgentDelegationTool<CallExternalAgentToolArgument> {

    private final ExternalAgentDelegationService delegationService;

    public CallExternalAgentTool(SubAgentToolScope toolScope,
                                 ExternalAgentDelegationService delegationService) {
        super(toolScope);
        this.delegationService = delegationService;
    }

    @Override
    protected Class<CallExternalAgentToolArgument> argumentType() {
        return CallExternalAgentToolArgument.class;
    }

    @Override
    protected String extractTask(CallExternalAgentToolArgument argument) {
        return argument.getTask();
    }

    @Override
    protected String extractWorkDir(CallExternalAgentToolArgument argument) {
        return argument.getWorkDir();
    }

    @Override
    protected ToolExecuteResult validateTargetArgument(CallExternalAgentToolArgument argument) {
        if (argument.getPeerKey() == null || argument.getPeerKey().isBlank()) {
            return ToolExecuteResult.err("未说明需要委派的外部 Agent 标识（peerKey）");
        }
        return null;
    }

    @Override
    protected ToolExecuteResult doDelegate(ToolExecution toolExecution,
                                           CallExternalAgentToolArgument argument,
                                           String workDir) {
        Long rootSessionId = toolScope.resolveRootSessionId(toolExecution);
        ExternalAgentDelegationService.DelegationResult result = delegationService.delegate(
                rootSessionId, argument.getPeerKey(), argument.getTask(), argument.getPrompt(), workDir);
        return result.success()
                ? ToolExecuteResult.success(result.payload())
                : ToolExecuteResult.err(result.payload());
    }
}
