package com.summit.dp.workflow.infrastructure.tools.checklist;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.anno.Tool;
import com.summit.core.anno.type.*;
import com.summit.core.tool.ConcurrentPolicy;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.core.tool.ToolExecutor;
import com.summit.dp.checklist.application.ChecklistCommand;
import com.summit.dp.checklist.application.ChecklistService;
import com.summit.dp.checklist.application.ChecklistVO;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.tools.application.port.ToolCatalog;
import com.summit.dp.workflow.infrastructure.tools.arguments.DeleteChecklistArgument;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 软删清单。
 *
 * <p>删除后不物理清除：未完成的步骤是「这件事到底做到哪」的证据，删掉就没有了。
 * 重复删除返回既有删除事实，不会因为重试而变成错误。</p>
 */
@Slf4j
@RequiredArgsConstructor
@Component
@Tool(
    id = ToolCatalog.DELETE_CHECKLIST,
    name = ToolCatalog.DELETE_CHECKLIST,
    executor = DeleteChecklistTool.class,
    description = """
        Soft-delete a checklist and free the session's active checklist slot while preserving full step history.
        Pass completeOpenSteps=true ONLY when all remaining work is genuinely finished, completing open steps atomically with deletion
        (for example, when finishing a "delete the whole checklist" step); existing terminal statuses such as FAILED or SKIPPED remain unchanged.
        When abandoning or replacing a task, omit completeOpenSteps or pass false to preserve unfinished history—never falsely mark work complete.
        Repeated deletion returns the existing deleted receipt without altering historical steps; this tool does not create or cancel create_plan approval cards.
        Returns only deletion status and counts, not full step text.
        """,
    parameters = @ObjectValue(
        properties = {
            @ToolProperty(key = "checklistId", value = @Value(
                type = ValueType.INTEGER,
                description = "Checklist ID from the latest authoritative snapshot.")),
            @ToolProperty(key = "completeOpenSteps", value = @Value(
                type = ValueType.BOOLEAN,
                description = "Explicit confirmation that all remaining work is complete, completing open steps upon deletion; defaults to false."))
        },
        required = {"checklistId"},
        additionalProperties = OptionalBoolean.FALSE),
    concurrentPolicy = ConcurrentPolicy.CONCURRENT,
    hasSideEffects = true,
    maxOutput = 2_000,
    timeout = 5_000L)
public class DeleteChecklistTool implements ToolExecutor {

    private final ObjectMapper objectMapper;
    private final ChecklistService checklistService;

    @Override
    public @NonNull ToolExecuteResult execute(ToolExecution toolExecution) {
        try {
            DeleteChecklistArgument argument = ChecklistToolSupport.parse(
                    toolExecution.getArgs(), DeleteChecklistArgument.class);
            ChecklistVO snapshot = checklistService.delete(ChecklistCommand.delete(
                    ChecklistToolSupport.sessionId(toolExecution), argument.getChecklistId(), argument.isCompleteOpenSteps()));
            return ToolExecuteResult.success(ChecklistToolSupport.renderReceipt(objectMapper, snapshot));
        } catch (ClientException e) {
            log.info("删除清单被拒绝: reason={}", e.getMessage());
            return ToolExecuteResult.err(e.getMessage());
        }
    }
}
