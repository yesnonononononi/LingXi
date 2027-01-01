package com.summit.lx.workflow.infrastructure.tools.checklist;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.anno.Tool;
import com.summit.core.tool.ConcurrentPolicy;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.core.tool.ToolExecutor;
import com.summit.lx.checklist.application.ChecklistCommand;
import com.summit.lx.checklist.application.ChecklistService;
import com.summit.lx.checklist.application.ChecklistVO;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.tools.application.port.ToolCatalog;
import com.summit.lx.workflow.infrastructure.tools.arguments.ModifyChecklistArgument;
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
        Modify a checklist title or steps: reword steps, add new PENDING steps, remove steps, or reorder them; omitted steps are preserved. stepIds come from get_current_checklist; create_plan creates approval cards.
        """,
    parametersJsonSchema = """
        {
          "type": "object",
          "properties": {
            "checklistId": {
              "type": "integer",
              "description": "Checklist ID; required when closed."
            },
            "newTitle": {
              "type": "string",
              "maxLength": 200,
              "description": "New title; omit to keep current."
            },
            "stepContents": {
              "type": "array",
              "description": "Reword steps; statuses preserved.",
              "items": {
                "type": "object",
                "properties": {
                  "stepId": { "type": "integer", "description": "Step ID from a snapshot." },
                  "content": { "type": "string", "maxLength": 500, "description": "New text." }
                },
                "required": ["stepId", "content"],
                "additionalProperties": false
              }
            },
            "addSteps": {
              "type": "array",
              "maxItems": 50,
              "description": "Appended in order; start as PENDING.",
              "items": { "type": "string", "minLength": 1, "maxLength": 500 }
            },
            "removeStepIds": {
              "type": "array",
              "description": "Step IDs to delete; cannot remove all steps.",
              "items": { "type": "integer" }
            },
            "orderedStepIds": {
              "type": "array",
              "description": "Full post-patch order; omit to keep current.",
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
