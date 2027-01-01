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
import com.summit.lx.checklist.domain.model.ChecklistRules;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.tools.application.port.ToolCatalog;
import com.summit.lx.workflow.infrastructure.tools.arguments.UpdateChecklistStepArgument;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** 开始与结果均由模型明确上报，界面不猜测正在处理哪一步。 */
@Slf4j
@RequiredArgsConstructor
@Component
@Tool(
    id = ToolCatalog.UPDATE_CHECKLIST_STEP,
    name = ToolCatalog.UPDATE_CHECKLIST_STEP,
    executor = UpdateChecklistStepTool.class,
    description = """
        Mark a step IN_PROGRESS before starting it, then report COMPLETED, FAILED, or SKIPPED when it finishes; never falsely mark work complete. Batch confirmed outcomes in updates. stepIds come from get_current_checklist; create_plan creates approval cards.
        """,
    parametersJsonSchema = """
        {
          "type": "object",
          "properties": {
            "checklistId": {
              "type": "integer",
              "description": "Checklist ID; omit for the active checklist, required when closed."
            },
            "stepId": {
              "type": "integer",
              "description": "Step ID from a snapshot, not a display number."
            },
            "status": {
              "type": "string",
              "enum": ["PENDING", "IN_PROGRESS", "COMPLETED", "FAILED", "SKIPPED"],
              "description": "New status."
            },
            "continueNextStep": {
              "type": "boolean",
              "description": "Terminal status only: also start the next open step."
            },
            "updates": {
              "type": "array",
              "description": "Batch of stepId/status entries; omit the single-step fields.",
              "minItems": 1,
              "maxItems": """ + ChecklistRules.MAX_STEPS + ",\n" + """
              "items": {
                "type": "object",
                "properties": {
                  "stepId": { "type": "integer", "description": "Step ID from a snapshot." },
                  "status": {
                    "type": "string",
                    "enum": ["PENDING", "IN_PROGRESS", "COMPLETED", "FAILED", "SKIPPED"]
                  }
                },
                "required": ["stepId", "status"],
                "additionalProperties": false
              }
            }
          },
          "oneOf": [
            { "required": ["stepId", "status"] },
            { "required": ["updates"] }
          ],
          "additionalProperties": false
        }
        """,
    concurrentPolicy = ConcurrentPolicy.CONCURRENT,
    hasSideEffects = true,
    maxOutput = 4_000,
    timeout = 5_000L)
public class UpdateChecklistStepTool implements ToolExecutor {

    private final ObjectMapper objectMapper;
    private final ChecklistService checklistService;

    @Override
    public @NonNull ToolExecuteResult execute(ToolExecution toolExecution) {
        try {
            UpdateChecklistStepArgument argument = ChecklistToolSupport.parse(
                    toolExecution.getArgs(), UpdateChecklistStepArgument.class);
            ChecklistVO snapshot = checklistService.updateStep(ChecklistCommand.builder()
                    .sessionId(ChecklistToolSupport.sessionId(toolExecution))
                    .checklistId(argument.getChecklistId())
                    .stepId(argument.getStepId())
                    .status(argument.getStatus())
                    .continueNextStep(argument.isContinueNextStep())
                    .updates(argument.getUpdates())
                    .build());
            return ToolExecuteResult.success(ChecklistToolSupport.renderReceipt(objectMapper, snapshot,
                    argument.getStepId(), argument.isContinueNextStep()));
        } catch (ClientException e) {
            log.info("更新清单步骤被拒绝: reason={}", e.getMessage());
            return ToolExecuteResult.err(e.getMessage());
        }
    }
}
