package com.summit.dp.workflow.infrastructure.tools.scheduled;

import com.summit.core.anno.Tool;
import com.summit.core.tool.ConcurrentPolicy;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.core.tool.ToolExecutor;
import com.summit.dp.execution.UnattendedGuard;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.tools.application.port.ToolCatalog;
import com.summit.dp.workflow.application.scheduled.ScheduledTaskPatch;
import com.summit.dp.workflow.application.scheduled.ScheduledTaskService;
import com.summit.dp.workflow.application.scheduled.ScheduledTaskVO;
import com.summit.dp.workflow.infrastructure.tools.arguments.ToolArgumentReader;
import com.summit.dp.workflow.infrastructure.tools.arguments.UpdateScheduledTaskArgument;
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
        修改已有定时任务，只覆盖传入的字段，未传的保持原值。
        修改调度要成套给参数：cron 给 cronExpression（可带 timezone），固定间隔给 interval。
        身份、权限档位与模型不在可改范围；本轮正在执行的任务拒绝修改。
        调用前先用 list_scheduled_tasks 拿到 taskId。
        """,
    parametersJsonSchema = """
        {
          "type": "object",
          "properties": {
            "taskId": {
              "type": "integer",
              "description": "要修改的任务 ID，取自 list_scheduled_tasks。"
            },
            "title": {
              "type": "string",
              "description": "新名称；省略保持原值。"
            },
            "inputText": {
              "type": "string",
              "description": "新的完整指令；任务看不到本会话，必须自洽。省略保持原值。"
            },
            "scheduleType": {
              "type": "string",
              "enum": ["FIXED_INTERVAL", "CRON"],
              "description": "新的调度类型；给了 cronExpression 即按 CRON 处理。省略保持原调度。"
            },
            "interval": {
              "type": "object",
              "description": "固定间隔的时长，值与单位分开给。",
              "properties": {
                "value": {
                  "type": "integer",
                  "minimum": 1,
                  "description": "间隔数值，如每 30 分钟填 30。"
                },
                "unit": {
                  "type": "string",
                  "enum": ["MINUTE", "HOUR", "DAY"],
                  "description": "间隔单位，不支持秒级。"
                }
              },
              "required": ["value", "unit"],
              "additionalProperties": false
            },
            "cronExpression": {
              "type": "string",
              "description": "5 段表达式（分 时 日 月 周），如 0 9 * * * 表示每天 09:00。"
            },
            "timezone": {
              "type": "string",
              "description": "cron 的业务时区（IANA 名）；省略沿用任务原时区。"
            },
            "targetSuccessCount": {
              "type": "integer",
              "minimum": 0,
              "description": "累计成功多少次后自动结束；0 表示改回不限次数。省略保持原值。"
            },
            "maxConsecutiveRetries": {
              "type": "integer",
              "minimum": 0,
              "description": "单轮失败后最多连续重试几次；省略保持原值。"
            },
            "retryIntervalPercent": {
              "type": "integer",
              "minimum": 1,
              "maximum": 100,
              "description": "重试窗口百分比（1-100）；省略保持原值。"
            },
            "runImmediately": {
              "type": "boolean",
              "description": "改完立刻跑一次；仅用户明确要求时置 true。"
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
        ToolExecuteResult unattended = UnattendedGuard.reject(toolExecution.getAttributes(), "修改定时任务");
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
        StringBuilder text = new StringBuilder("已修改定时任务 #").append(task.getId());
        if (ScheduledTaskToolSupport.hasText(task.getTitle())) {
            text.append("「").append(task.getTitle()).append("」");
        }
        return text.append("；").append(ScheduledTaskToolSupport.describePlan(task)).append("。").toString();
    }
}
