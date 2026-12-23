package com.summit.lx.workflow.infrastructure.tools.checklist;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.anno.Tool;
import com.summit.core.anno.type.*;
import com.summit.core.tool.ConcurrentPolicy;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.core.tool.ToolExecutor;
import com.summit.lx.checklist.application.ChecklistCommand;
import com.summit.lx.checklist.application.ChecklistService;
import com.summit.lx.checklist.application.ChecklistVO;
import com.summit.lx.checklist.domain.model.ChecklistRules;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.tools.application.port.ToolCatalog;
import com.summit.lx.workflow.infrastructure.tools.arguments.CreateChecklistArgument;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 创建执行清单：一次给出标题与全部步骤。
 *
 * <p>与 {@code create_plan} 的边界写进了工具描述里：本工具不产生审批卡片、不阻塞执行，
 * 只登记「这次要做哪几步」；必须等用户批准计划时仍然用 {@code create_plan}。</p>
 */
@Slf4j
@RequiredArgsConstructor
@Component
@Tool(
    id = ToolCatalog.CREATE_CHECKLIST,
    name = ToolCatalog.CREATE_CHECKLIST,
    executor = CreateChecklistTool.class,
    description = """
        Create an execution checklist for multi-step tasks and keep it updated while working; single-step tasks do not need a checklist.
        This tool only tracks execution steps and does not block execution; use create_plan when user approval is required.
        Creation returns only the checklist identifier and status counts; call get_current_checklist when you need stable stepIds and full contents.
        At most one ACTIVE checklist is allowed per session.
        """,
    parameters = @ObjectValue(
        properties = {
            @ToolProperty(key = "title", value = @Value(
                type = ValueType.STRING,
                description = "Short goal of the checklist, e.g. the task being executed.")),
            @ToolProperty(key = "steps", value = @Value(
                type = ValueType.ARRAY,
                arrayValue = @ArrayValue(itemType = ScalarType.STRING,
                    minItems = ChecklistRules.MIN_STEPS, maxItems = ChecklistRules.MAX_STEPS),
                description = "Step contents in execution order; each step must be a concrete action."))
        },
        required = {"title", "steps"},
        additionalProperties = OptionalBoolean.FALSE),
    concurrentPolicy = ConcurrentPolicy.CONCURRENT,
    hasSideEffects = true,
    maxOutput = 4_000,
    timeout = 5_000L)
public class CreateChecklistTool implements ToolExecutor {

    private final ObjectMapper objectMapper;
    private final ChecklistService checklistService;

    @Override
    public @NonNull ToolExecuteResult execute(ToolExecution toolExecution) {
        try {
            CreateChecklistArgument argument = ChecklistToolSupport.parse(
                    toolExecution.getArgs(), CreateChecklistArgument.class);
            ChecklistVO snapshot = checklistService.create(ChecklistCommand.create(
                    ChecklistToolSupport.sessionId(toolExecution),
                    ChecklistToolSupport.agentId(toolExecution),
                    argument.getTitle(),
                    argument.getSteps()));
            return ToolExecuteResult.success(ChecklistToolSupport.renderReceipt(objectMapper, snapshot));
        } catch (ClientException e) {
            // 业务拒绝（已有活动清单、空步骤、超长标题）一律回可读文案，模型据此自行纠正
            log.info("创建清单被拒绝: reason={}", e.getMessage());
            return ToolExecuteResult.err(e.getMessage());
        }
    }
}
