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
import com.summit.dp.checklist.domain.model.ChecklistRules;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.tools.application.port.ToolCatalog;
import com.summit.dp.workflow.infrastructure.tools.arguments.UpdateChecklistStepArgument;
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
        Mark a step IN_PROGRESS before starting it, and report COMPLETED, FAILED, or SKIPPED in parallel in the same turn as your next batch of tool calls as soon as each step finishes—do not batch up all updates at the very end, and never falsely mark work complete just to clear the checklist.
        Use updates for batch reporting only when multiple outcomes are genuinely confirmed in the same turn (you may also explicitly mark the next step IN_PROGRESS).
        All steps in a batch must belong to the same checklist with no duplicates; any invalid entry rejects the entire batch. Batch receipts return only checklist status and counts.
        Steps can be reverted to PENDING or IN_PROGRESS or have terminal statuses corrected while preserving stepId.
        Closed checklists require an explicit checklistId; re-activates if open steps remain after the change (requires no other active checklist in the session).
        DELETED checklists cannot be modified; same-status retries return the existing receipt without refreshing timestamps or reminder allowance.
        PENDING and IN_PROGRESS do not count as completion progress and do not refresh reminder allowance.
        Aggregate status is ACTIVE while open steps remain, COMPLETED if all succeeded, FAILED if closed with failures, or CLOSED if closed with skipped steps.
        When reporting a terminal status on a single step, you may pass continueNextStep=true to atomically mark the first open step after it as IN_PROGRESS,
        skipping terminal steps automatically (no-op if none follow). Defaults to false; cannot be used when reverting to an open status.
        Same-status retries do not start another step; returns only status counts and identifiers/statuses of the updated step and next step, not full text.
        Call get_current_checklist when you need the full checklist or step contents.
        stepId is a 19-digit ID—copy it verbatim from the authoritative snapshot without shortening.
        This tool only maintains execution checklists; create_plan creates approval cards.
        """,
    parametersJsonSchema = """
        {
          "type": "object",
          "properties": {
            "checklistId": {
              "type": "integer",
              "description": "Authoritative checklist ID; omit to target the session's active checklist, required when updating a closed checklist."
            },
            "stepId": {
              "type": "integer",
              "description": "Stable step ID from the authoritative snapshot for a single-step update; do not use display sequence numbers."
            },
            "status": {
              "type": "string",
              "enum": ["PENDING", "IN_PROGRESS", "COMPLETED", "FAILED", "SKIPPED"],
              "description": "Actual step status for a single-step update."
            },
            "continueNextStep": {
              "type": "boolean",
              "description": "Set to true only when reporting a terminal status on a single step to start the first following open step."
            },
            "updates": {
              "type": "array",
              "description": "Batch update entries with stepId and target status; omit top-level stepId, status, and continueNextStep when using updates.",
              "minItems": 1,
              "maxItems": """ + ChecklistRules.MAX_STEPS + ",\n" + """
              "items": {
                "type": "object",
                "properties": {
                  "stepId": { "type": "integer", "description": "Stable step ID from the authoritative snapshot." },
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
