package com.summit.lx.workflow.infrastructure.tools.scheduled;

import com.summit.core.anno.Tool;
import com.summit.core.tool.ConcurrentPolicy;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.core.tool.ToolExecutor;
import com.summit.lx.execution.UnattendedGuard;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.tools.application.port.ToolCatalog;
import com.summit.lx.workflow.application.scheduled.ScheduledTaskPatch;
import com.summit.lx.workflow.application.scheduled.ScheduledTaskService;
import com.summit.lx.workflow.application.scheduled.ScheduledTaskVO;
import com.summit.lx.workflow.infrastructure.tools.arguments.ToolArgumentReader;
import com.summit.lx.workflow.infrastructure.tools.arguments.UpdateScheduledTaskArgument;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 修改已有定时任务：只覆盖模型给了的字段，没给的沿用现值。
 *
 * <p><b>补丁而非整体覆盖</b>：用户说「把它改成每天九点」时，模型只该动调度，不该被迫重述指令，
 * 更不该因为没填某个字段把任务配置抹掉。字段的合并与校验全部由
 * {@link ScheduledTaskService#patch} 一处判定，工具不复制第二份口径。</p>
 *
 * <p><b>身份与权限不在参数里</b>：任务创建时固化，改任务不改「谁在跑、能改什么」。
 * 运行中的任务拒绝修改，由服务层的执行闸门给出可执行提示。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
@Tool(
    id = ToolCatalog.UPDATE_SCHEDULED_TASK,
    name = ToolCatalog.UPDATE_SCHEDULED_TASK,
    executor = UpdateScheduledTaskTool.class,
    description = """
        Update an existing scheduled task, overwriting only the provided fields and keeping omitted fields unchanged.
        Provide complete schedule parameters when changing the schedule: cronExpression (optionally with timezone) for CRON, or interval for FIXED_INTERVAL.
        Agent identity, permission mode, and model cannot be changed; tasks currently running a cycle cannot be updated.
        Call list_scheduled_tasks first to obtain taskId.
        """,
    parametersJsonSchema = """
        {
          "type": "object",
          "properties": {
            "taskId": {
              "type": "integer",
              "description": "ID of the task to update, obtained from list_scheduled_tasks."
            },
            "title": {
              "type": "string",
              "description": "New task name; omit to keep unchanged."
            },
            "inputText": {
              "type": "string",
              "description": "New full instruction; the task cannot see this conversation and must be self-contained. Omit to keep unchanged."
            },
            "scheduleType": {
              "type": "string",
              "enum": ["FIXED_INTERVAL", "CRON"],
              "description": "New schedule type; defaults to CRON if cronExpression is provided. Omit to keep the current schedule."
            },
            "interval": {
              "type": "object",
              "description": "Fixed interval duration with separate value and unit.",
              "properties": {
                "value": {
                  "type": "integer",
                  "minimum": 1,
                  "description": "Interval value, e.g. 30 for every 30 minutes."
                },
                "unit": {
                  "type": "string",
                  "enum": ["MINUTE", "HOUR", "DAY"],
                  "description": "Interval unit; seconds are not supported."
                }
              },
              "required": ["value", "unit"],
              "additionalProperties": false
            },
            "cronExpression": {
              "type": "string",
              "description": "5-field expression (minute hour day month weekday), e.g. 0 9 * * * for daily at 09:00."
            },
            "timezone": {
              "type": "string",
              "description": "IANA timezone for cron; omit to keep the task's current timezone."
            },
            "targetSuccessCount": {
              "type": "integer",
              "minimum": 0,
              "description": "Auto-complete after this many cumulative successful runs; 0 resets to unlimited. Omit to keep unchanged."
            },
            "maxConsecutiveRetries": {
              "type": "integer",
              "minimum": 0,
              "description": "Maximum consecutive retries after a failed run; omit to keep unchanged."
            },
            "retryIntervalPercent": {
              "type": "integer",
              "minimum": 1,
              "maximum": 100,
              "description": "Retry window percentage (1-100); omit to keep unchanged."
            },
            "runImmediately": {
              "type": "boolean",
              "description": "Run once immediately after updating; set to true only when the user explicitly requests it."
            }
          },
          "required": ["taskId"],
          "additionalProperties": false
        }
        """,
    concurrentPolicy = ConcurrentPolicy.CONCURRENT,
    hasSideEffects = true,
    maxOutput = 3_000,
    timeout = 8_000L)
public class UpdateScheduledTaskTool implements ToolExecutor {

    private final ScheduledTaskService scheduledTaskService;

    @Override
    public @NonNull ToolExecuteResult execute(ToolExecution toolExecution) {
        ToolExecuteResult unattended = UnattendedGuard.reject(toolExecution.getAttributes(), "updating scheduled tasks");
        if (unattended != null) {
            return unattended;
        }
        try {
            UpdateScheduledTaskArgument argument = ToolArgumentReader.read(
                    toolExecution.getArgs(), UpdateScheduledTaskArgument.class);
            ScheduledTaskVO task = scheduledTaskService.patch(
                    ScheduledTaskToolSupport.requireTaskId(argument.getTaskId()), toPatch(argument));
            return ToolExecuteResult.success(renderReceipt(task));
        } catch (ClientException rejected) {
            log.info("修改定时任务被拒绝: reason={}", rejected.getMessage());
            return ToolExecuteResult.err(rejected.getMessage());
        }
    }

    /**
     * 参数翻译成补丁：留空的字段原样传 {@code null}，由服务层按「null 即保持现值」处理。
     *
     * <p>调度参数按判别码二选一，另一组一律置空 —— 同时下传两套会让服务层无从判断该认哪一组。</p>
     */
    private static ScheduledTaskPatch toPatch(UpdateScheduledTaskArgument argument) {
        String scheduleType = ScheduledTaskToolSupport.inferScheduleType(
                argument.getScheduleType(), argument.getCronExpression());
        boolean cron = ScheduledTaskToolSupport.CRON.equals(scheduleType);
        boolean scheduleTouched = ScheduledTaskToolSupport.hasText(argument.getScheduleType())
                || argument.getInterval() != null
                || ScheduledTaskToolSupport.hasText(argument.getCronExpression());
        return new ScheduledTaskPatch(
                argument.getTitle(),
                argument.getInputText(),
                scheduleTouched ? scheduleType : null,
                scheduleTouched && !cron ? ScheduledTaskToolSupport.intervalMillis(argument.getInterval()) : null,
                cron ? argument.getCronExpression() : null,
                cron ? argument.getTimezone() : null,
                argument.getRetryIntervalPercent(),
                argument.getTargetSuccessCount(),
                argument.getMaxConsecutiveRetries(),
                argument.getRunImmediately());
    }

    private static String renderReceipt(ScheduledTaskVO task) {
        StringBuilder text = new StringBuilder("Updated scheduled task #").append(task.getId());
        if (ScheduledTaskToolSupport.hasText(task.getTitle())) {
            text.append(" \"").append(task.getTitle()).append("\"");
        }
        return text.append("; ").append(ScheduledTaskToolSupport.describePlan(task)).append(".").toString();
    }
}
