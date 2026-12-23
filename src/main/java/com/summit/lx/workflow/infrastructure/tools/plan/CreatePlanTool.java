package com.summit.lx.workflow.infrastructure.tools.plan;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.anno.Tool;
import com.summit.core.anno.type.*;
import com.summit.core.tool.ConcurrentPolicy;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.core.tool.ToolExecutor;
import com.summit.lx.execution.UnattendedGuard;
import com.summit.lx.toolcall.application.command.ToolCallRegisterCommand;
import com.summit.lx.toolcall.application.convert.ToolCallConverter;
import com.summit.lx.toolcall.application.service.ToolCallRegistrar;
import com.summit.lx.toolcall.domain.model.ToolCallKind;
import com.summit.lx.tools.application.port.ToolCatalog;
import com.summit.lx.workflow.infrastructure.harness.ExecutionIdentity;
import com.summit.lx.workflow.infrastructure.tools.arguments.PlanCreateArgument;
import com.summit.lx.workflow.infrastructure.tools.arguments.ToolArgumentException;
import com.summit.lx.workflow.infrastructure.tools.arguments.ToolArgumentReader;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** 只登记准备中的计划，旧执行退出后才开放审批。 */
@Slf4j
@RequiredArgsConstructor
@Component
@Tool(
    id = ToolCatalog.CREATE_PLAN,
    name = ToolCatalog.CREATE_PLAN,
    executor = CreatePlanTool.class,
    description = """
        Create a plan for the given task.
        The user may have embedded some tips in your plan so it is common if you see other text that differs from the original plan text.
        However, you don't ignore them.
        """,
    parameters = @ObjectValue(
        properties = {
            @ToolProperty(key = "title", value = @Value(
                type = ValueType.STRING,
                description = "The title of the plan to create.")),
            @ToolProperty(key = "text", value = @Value(
                type = ValueType.STRING,
                description = "The text of the plan to create. it is displayed by the format of MARKDOWN"))
        },
        required = {"title"},
        additionalProperties = OptionalBoolean.FALSE),
    concurrentPolicy = ConcurrentPolicy.SERIAL,
    hasSideEffects = false,
    maxOutput = 5_000,
    timeout = 6_000L)
public class CreatePlanTool implements ToolExecutor {

    private final ObjectMapper objectMapper;
    private final ToolCallRegistrar registrar;
    private final ToolCallConverter converter;

    @Override
    public @NonNull ToolExecuteResult execute(ToolExecution toolExecution) {
        ToolExecuteResult unattended = UnattendedGuard.reject(toolExecution.getAttributes(), "creating an approval plan");
        if (unattended != null) {
            return unattended;
        }
        String args = toolExecution.getArgs();
        try {
            PlanCreateArgument argument = ToolArgumentReader.read(args, PlanCreateArgument.class);
            long executionId = Long.parseLong(toolExecution.getExecutionId());
            long sessionId = ExecutionIdentity.sessionId(toolExecution);
            String toolCallId = toolExecution.getId();

            registrar.registerPromise(ToolCallRegisterCommand.promise(
                    toolCallId, sessionId, executionId, ToolCatalog.CREATE_PLAN, ToolCallKind.PLAN,
                    argument.getTitle(),
                    converter.planContent(argument.getTitle(), argument.getText()),
                    converter.rawInput(args)));
            // 工具结果保持中性：模型已看到自己提交的计划书，用户回复随后以 User Reply 系统消息进入上下文。
            return ToolExecuteResult.promise("Waiting for the user.");
        } catch (ToolArgumentException e) {
            log.info("计划参数不可用: reason={}", e.getMessage());
            return ToolExecuteResult.err(e.getMessage());
        }
    }
}
