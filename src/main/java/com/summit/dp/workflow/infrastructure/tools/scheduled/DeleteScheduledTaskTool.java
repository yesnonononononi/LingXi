package com.summit.dp.workflow.infrastructure.tools.scheduled;

import com.summit.core.anno.Tool;
import com.summit.core.tool.ConcurrentPolicy;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.core.tool.ToolExecutor;
import com.summit.dp.execution.UnattendedGuard;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.tools.application.port.ToolCatalog;
import com.summit.dp.workflow.application.scheduled.ScheduledTaskService;
import com.summit.dp.workflow.application.scheduled.ScheduledTaskVO;
import com.summit.dp.workflow.infrastructure.tools.arguments.DeleteScheduledTaskArgument;
import com.summit.dp.workflow.infrastructure.tools.arguments.ToolArgumentReader;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 删除定时任务：连带清掉它派生出的全部审计会话与图片附件。
 *
 * <p><b>不可恢复</b>：审计会话只挂在这个任务上，普通侧栏本就按来源过滤掉它们，
 * 任务一删就再没有入口能打开，所以级联清理是删除的一部分而不是额外动作 —— 留着只是孤儿数据。</p>
 *
 * <p>只按 {@code taskId} 定位，不接受按标题猜：删错任务的代价是执行历史一起消失。
 * 运行中的任务拒绝删除，先暂停或等本轮结束，由服务层给出可执行提示。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
@Tool(
    id = ToolCatalog.DELETE_SCHEDULED_TASK,
    name = ToolCatalog.DELETE_SCHEDULED_TASK,
    executor = DeleteScheduledTaskTool.class,
    description = """
        Delete a scheduled task along with all of its derived audit sessions and image attachments (irreversible).
        Tasks currently running a cycle cannot be deleted; pause them or wait for the current run to finish.
        Call only when the user explicitly asks to delete a task; call list_scheduled_tasks first to confirm the actual taskId.
        """,
    parametersJsonSchema = """
        {
          "type": "object",
          "properties": {
            "taskId": {
              "type": "integer",
              "description": "ID of the task to delete, obtained from list_scheduled_tasks."
            }
          },
          "required": ["taskId"],
          "additionalProperties": false
        }
        """,
    concurrentPolicy = ConcurrentPolicy.CONCURRENT,
    hasSideEffects = true,
    maxOutput = 2_000,
    timeout = 8_000L)
public class DeleteScheduledTaskTool implements ToolExecutor {

    private final ScheduledTaskService scheduledTaskService;

    @Override
    public @NonNull ToolExecuteResult execute(ToolExecution toolExecution) {
        ToolExecuteResult unattended = UnattendedGuard.reject(toolExecution.getAttributes(), "deleting scheduled tasks");
        if (unattended != null) {
            return unattended;
        }
        try {
            DeleteScheduledTaskArgument argument = ToolArgumentReader.read(
                    toolExecution.getArgs(), DeleteScheduledTaskArgument.class);
            long taskId = ScheduledTaskToolSupport.requireTaskId(argument.getTaskId());
            // 先取快照：删除后任务行与审计会话一起消失，回执里的名字只能在这之前拿到。
            ScheduledTaskVO task = scheduledTaskService.findById(taskId);
            scheduledTaskService.delete(taskId);
            return ToolExecuteResult.success(renderReceipt(task));
        } catch (ClientException rejected) {
            log.info("删除定时任务被拒绝: reason={}", rejected.getMessage());
            return ToolExecuteResult.err(rejected.getMessage());
        }
    }

    private static String renderReceipt(ScheduledTaskVO task) {
        StringBuilder text = new StringBuilder("Deleted scheduled task #").append(task.getId());
        if (ScheduledTaskToolSupport.hasText(task.getTitle())) {
            text.append(" \"").append(task.getTitle()).append("\"");
        }
        return text.append(", along with its audit sessions and image attachments.").toString();
    }
}
