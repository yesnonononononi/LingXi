package com.summit.dp.workflow.infrastructure.tools.checklist;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.anno.Tool;
import com.summit.core.anno.type.ObjectValue;
import com.summit.core.anno.type.OptionalBoolean;
import com.summit.core.tool.ConcurrentPolicy;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.core.tool.ToolExecutor;
import com.summit.dp.checklist.application.ChecklistService;
import com.summit.dp.checklist.application.ChecklistVO;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.tools.application.port.ToolCatalog;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** 会话只取执行上下文，模型不能借查询工具读取其他会话的清单。 */
@Slf4j
@Component
@RequiredArgsConstructor
@Tool(
    id = ToolCatalog.GET_CURRENT_CHECKLIST,
    name = ToolCatalog.GET_CURRENT_CHECKLIST,
    executor = GetCurrentChecklistTool.class,
    description = """
        View the full execution checklist for the current session, returning stable stepIds, order, step contents, and latest statuses.
        Call on demand to obtain step IDs, verify full contents, or recover a forgotten checklist; write tools return compact receipts only.
        Returns the active checklist first, or otherwise the most recent checklist; checklist is null if none exists or the latest was deleted.
        Takes no parameters; session ownership comes from execution context. Read-only, does not modify steps, and does not create create_plan approval cards.
        """,
    parameters = @ObjectValue(additionalProperties = OptionalBoolean.FALSE),
    concurrentPolicy = ConcurrentPolicy.CONCURRENT,
    hasSideEffects = false,
    maxOutput = 64_000,
    timeout = 5_000L)
public class GetCurrentChecklistTool implements ToolExecutor {

    private final ObjectMapper objectMapper;
    private final ChecklistService checklistService;

    @Override
    public @NonNull ToolExecuteResult execute(ToolExecution toolExecution) {
        try {
            ChecklistVO snapshot = checklistService.findCurrent(ChecklistToolSupport.sessionId(toolExecution)).orElse(null);
            return ToolExecuteResult.success(ChecklistToolSupport.renderSnapshot(objectMapper, snapshot));
        } catch (ClientException e) {
            log.info("查看当前清单被拒绝: reason={}", e.getMessage());
            return ToolExecuteResult.err(e.getMessage());
        }
    }
}
