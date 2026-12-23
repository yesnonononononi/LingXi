package com.summit.dp.workflow.infrastructure.tools.checklist;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.anno.Tool;
import com.summit.core.anno.type.*;
import com.summit.core.tool.ConcurrentPolicy;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.core.tool.ToolExecutor;
import com.summit.dp.checklist.application.ChecklistService;
import com.summit.dp.checklist.application.ChecklistVO;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.tools.application.port.ToolCatalog;
import com.summit.dp.workflow.infrastructure.tools.arguments.GetChecklistArgument;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 按标识审计一份清单的全部历史。
 *
 * <p>存在的理由只有一个：删除是软删，历史必须能被重新读到，否则「保留现场」只是数据库里的一句自我安慰。
 * 它不改变任何状态，也不参与「还剩什么没做」的判定。</p>
 */
@Slf4j
@RequiredArgsConstructor
@Component
@Tool(
    id = ToolCatalog.GET_CHECKLIST,
    name = ToolCatalog.GET_CHECKLIST,
    executor = GetChecklistTool.class,
    description = """
        Read a checklist snapshot by checklistId in any status (ACTIVE/COMPLETED/CLOSED/FAILED/UNFINISHED/DELETED)
        to review closed or deleted history; returns full step text, statuses, and progressVersion.
        Read-only: does not modify steps, advance versions, or create create_plan approval cards; use get_current_checklist to continue active work.
        Session ownership is taken from execution context and cross-session access is rejected; returns success with checklist=null if not found.
        This tool only reads execution checklist history; create_plan creates approval cards.
        """,
    parameters = @ObjectValue(
        properties = {
            @ToolProperty(key = "checklistId", value = @Value(
                type = ValueType.INTEGER,
                description = "Checklist ID from an authoritative snapshot, typically from get_current_checklist or a prior receipt."))
        },
        required = {"checklistId"},
        additionalProperties = OptionalBoolean.FALSE),
    concurrentPolicy = ConcurrentPolicy.CONCURRENT,
    hasSideEffects = false,
    maxOutput = 64_000,
    timeout = 5_000L)
public class GetChecklistTool implements ToolExecutor {

    private final ObjectMapper objectMapper;
    private final ChecklistService checklistService;

    @Override
    public @NonNull ToolExecuteResult execute(ToolExecution toolExecution) {
        try {
            GetChecklistArgument argument = ChecklistToolSupport.parse(
                    toolExecution.getArgs(), GetChecklistArgument.class);
            ChecklistVO snapshot = checklistService.findById(
                    ChecklistToolSupport.sessionId(toolExecution), argument.getChecklistId()).orElse(null);
            return ToolExecuteResult.success(ChecklistToolSupport.renderSnapshot(objectMapper, snapshot));
        } catch (ClientException e) {
            log.info("按标识查询清单被拒绝: reason={}", e.getMessage());
            return ToolExecuteResult.err(e.getMessage());
        }
    }
}
