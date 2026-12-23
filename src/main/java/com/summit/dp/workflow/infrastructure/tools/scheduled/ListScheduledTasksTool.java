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
import com.summit.dp.workflow.infrastructure.tools.arguments.ListScheduledTasksArgument;
import com.summit.dp.workflow.infrastructure.tools.arguments.ToolArgumentException;
import com.summit.dp.workflow.infrastructure.tools.arguments.ToolArgumentReader;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 列出已有定时任务的摘要：给模型一个「先看再建」的入口，避免重复创建同一个周期任务。
 *
 * <p>只读：不改任务、不触发运行。回执刻意做成每任务一行的短摘要，任务条数再多也不会把
 * 上下文撑爆 —— 详情去顶栏「定时任务」面板看。</p>
 *
 * <p>也是修改与删除的唯一 ID 来源：那两个工具只认任务标识，模型必须先从这里拿到真实的
 * {@code #id}，而不是凭标题猜。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
@Tool(
    id = ToolCatalog.LIST_SCHEDULED_TASKS,
    name = ToolCatalog.LIST_SCHEDULED_TASKS,
    executor = ListScheduledTasksTool.class,
    description = """
        List existing scheduled tasks with a one-line summary each (schedule, status, next run).
        Call this before create_scheduled_task to avoid creating a duplicate, and when the user asks
        which recurring tasks already exist. Also the only source of taskId for
        update_scheduled_task and delete_scheduled_task.
        Read-only: it never changes a task and never triggers a run.
        """,
    parametersJsonSchema = """
        {
          "type": "object",
          "properties": {
            "status": {
              "type": "string",
              "enum": ["ACTIVE", "PAUSED", "COMPLETED"],
              "description": "Filter by task status; omit for all. ACTIVE=running, PAUSED=paused, COMPLETED=finished."
            },
            "limit": {
              "type": "integer",
              "minimum": 1,
              "description": "Maximum number of tasks to return; defaults to 20. If exceeded, the receipt notes the total count."
            }
          },
          "additionalProperties": false
        }
        """,
    concurrentPolicy = ConcurrentPolicy.CONCURRENT,
    hasSideEffects = false,
    maxOutput = 4_000,
    timeout = 5_000L)
public class ListScheduledTasksTool implements ToolExecutor {

    private static final int DEFAULT_LIMIT = 20;
    private static final Set<String> STATUSES = Set.of("ACTIVE", "PAUSED", "COMPLETED");

    private final ScheduledTaskService scheduledTaskService;

    @Override
    public @NonNull ToolExecuteResult execute(ToolExecution toolExecution) {
        ToolExecuteResult unattended = UnattendedGuard.reject(toolExecution.getAttributes(), "listing scheduled tasks");
        if (unattended != null) {
            return unattended;
        }
        try {
            ListScheduledTasksArgument argument = ToolArgumentReader.read(
                    toolExecution.getArgs(), ListScheduledTasksArgument.class);
            String status = normalizeStatus(argument.getStatus());
            int limit = argument.getLimit() == null ? DEFAULT_LIMIT : argument.getLimit();
            List<ScheduledTaskVO> matched = scheduledTaskService.list().stream()
                    .filter(task -> status == null || status.equals(task.getStatus()))
                    .toList();
            return ToolExecuteResult.success(render(matched, limit));
        } catch (ClientException rejected) {
            log.info("查询定时任务被拒绝: reason={}", rejected.getMessage());
            return ToolExecuteResult.err(rejected.getMessage());
        }
    }

    private static String normalizeStatus(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if (!STATUSES.contains(normalized)) {
            throw new ToolArgumentException("Unsupported status: " + raw + "; valid options: ACTIVE / PAUSED / COMPLETED");
        }
        return normalized;
    }

    private static String render(List<ScheduledTaskVO> tasks, int limit) {
        if (tasks.isEmpty()) {
            return "No scheduled tasks found.";
        }
        StringBuilder text = new StringBuilder("Total ").append(tasks.size()).append(" scheduled task(s)");
        if (tasks.size() > limit) {
            text.append(", showing the first ").append(limit);
        }
        text.append(":");
        tasks.stream().limit(limit).forEach(task -> text.append("\n- ").append(describe(task)));
        return text.toString();
    }

    private static String describe(ScheduledTaskVO task) {
        StringBuilder line = new StringBuilder("#").append(task.getId());
        if (ScheduledTaskToolSupport.hasText(task.getTitle())) {
            line.append(" \"").append(task.getTitle()).append("\"");
        }
        line.append(" ").append(ScheduledTaskToolSupport.describePlan(task));
        return line.toString();
    }
}
