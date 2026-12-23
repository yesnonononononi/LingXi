package com.summit.dp.workflow.infrastructure.tools.checklist;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.anno.Tool;
import com.summit.core.tool.ConcurrentPolicy;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.core.tool.ToolExecutor;
import com.summit.dp.checklist.application.ChecklistCommand;
import com.summit.dp.checklist.application.ChecklistService;
import com.summit.dp.checklist.application.ChecklistVO;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.tools.application.port.ToolCatalog;
import com.summit.dp.workflow.infrastructure.tools.arguments.ModifyChecklistArgument;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 修改清单结构：改标题、改步骤文案、增删与重排步骤。
 *
 * <p>参数是<b>显式补丁</b>（嵌套数组），所以用 {@code parametersJsonSchema} 而不是注解根对象：
 * 注解只表达标量与标量数组，嵌套对象必须写 schema。
 * 补丁语义：没出现的步骤不会消失；已有步骤 ID 不变；新增步骤一律待处理。</p>
 */
@Slf4j
@RequiredArgsConstructor
@Component
@Tool(
    id = ToolCatalog.MODIFY_CHECKLIST,
    name = ToolCatalog.MODIFY_CHECKLIST,
    executor = ModifyChecklistTool.class,
    description = """
        Modify the title, step contents, structure, or order of any non-deleted execution checklist; closed checklists require an explicit checklistId.
        Removing steps requires explicit removeStepIds; omitted steps are preserved, and existing stepIds and statuses do not change when rewording.
        Newly added steps start as PENDING; all steps cannot be removed, and orderedStepIds must cover the exact post-patch set of steps.
        Re-activates if open steps remain after an actual change (requires no other active checklist in the session; an empty patch does not re-activate).
        Aggregate status is derived from steps: COMPLETED if all succeeded, FAILED if any failed, CLOSED if no failures but any skipped.
        This tool does not create approval cards; use create_plan when user approval is needed.
        Returns only checklist ID and status counts; call get_current_checklist for updated stepIds, order, or full content.
        """,
    parametersJsonSchema = """
        {
          "type": "object",
          "properties": {
            "checklistId": {
              "type": "integer",
              "description": "Authoritative checklist ID; required for closed checklists, optional to target the active checklist."
            },
            "newTitle": {
              "type": "string",
              "maxLength": 200,
              "description": "New checklist title. Omit to keep the current title."
            },
            "stepContents": {
              "type": "array",
              "description": "Reword existing steps. Status is preserved, so finished steps stay finished.",
              "items": {
                "type": "object",
                "properties": {
                  "stepId": { "type": "integer", "description": "Stable step id from the snapshot." },
                  "content": { "type": "string", "maxLength": 500, "description": "New step content." }
                },
                "required": ["stepId", "content"],
                "additionalProperties": false
              }
            },
            "addSteps": {
              "type": "array",
              "maxItems": 50,
              "description": "New step contents appended in order; they always start as PENDING.",
              "items": { "type": "string", "minLength": 1, "maxLength": 500 }
            },
            "removeStepIds": {
              "type": "array",
              "description": "Step ids to delete. All steps cannot be removed at once.",
              "items": { "type": "integer" }
            },
            "orderedStepIds": {
              "type": "array",
              "description": "Complete step order after the patch. Omit to keep the current order.",
              "items": { "type": "integer" }
            }
          },
          "required": ["checklistId"],
          "additionalProperties": false
        }
        """,
    concurrentPolicy = ConcurrentPolicy.CONCURRENT,
    hasSideEffects = true,
    maxOutput = 4_000,
    timeout = 5_000L)
public class ModifyChecklistTool implements ToolExecutor {

    private final ObjectMapper objectMapper;
    private final ChecklistService checklistService;

    @Override
    public @NonNull ToolExecuteResult execute(ToolExecution toolExecution) {
        try {
            ModifyChecklistArgument argument = ChecklistToolSupport.parse(
                    toolExecution.getArgs(), ModifyChecklistArgument.class);
            ChecklistVO snapshot = checklistService.modify(ChecklistCommand.modify(
                    ChecklistToolSupport.sessionId(toolExecution),
                    argument.getChecklistId(),
                    argument.getNewTitle(),
                    contentPatches(argument),
                    argument.getAddSteps(),
                    argument.getRemoveStepIds(),
                    argument.getOrderedStepIds()));
            return ToolExecuteResult.success(ChecklistToolSupport.renderReceipt(objectMapper, snapshot));
        } catch (ClientException e) {
            log.info("修改清单被拒绝: reason={}", e.getMessage());
            return ToolExecuteResult.err(e.getMessage());
        }
    }

    /** 把工具的嵌套参数翻译成应用层补丁项，隔离两边字段名。 */
    private List<ChecklistCommand.StepContent> contentPatches(ModifyChecklistArgument argument) {
        if (argument.getStepContents() == null || argument.getStepContents().isEmpty()) {
            return List.of();
        }
        return argument.getStepContents().stream()
                .filter(patch -> patch != null)
                .map(patch -> new ChecklistCommand.StepContent(patch.getStepId(), patch.getContent()))
                .toList();
    }
}
