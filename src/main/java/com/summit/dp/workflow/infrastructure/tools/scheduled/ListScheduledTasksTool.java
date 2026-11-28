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

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * 列出已有定时任务的摘要：给模型一个「先看再建」的入口，避免重复创建同一个周期任务。
 *
 * <p>只读：不改任务、不触发运行。回执刻意做成每任务一行的短摘要，任务条数再多也不会把
 * 上下文撑爆 —— 详情去顶栏「定时任务」面板看。</p>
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
        which recurring tasks already exist.
        Read-only: it never changes a task and never triggers a run.
        """,
    parametersJsonSchema = """
        {
          "type": "object",
          "properties": {
            "status": {
              "type": "string",
              "enum": ["ACTIVE", "PAUSED", "COMPLETED"],
              "description": "只看某一类任务；省略表示全部。ACTIVE=在跑，PAUSED=已暂停，COMPLETED=已结束。"
            },
            "limit": {
              "type": "integer",
              "minimum": 1,
              "description": "最多返回多少条；省略为 20。超出时回执提示总数。"
            }
          },
          "additionalProperties": false
        }
        """,
    concurrentPolicy = ConcurrentPolicy.READ_ONLY,
    maxOutput = 4_000,
    timeout = 5_000L)
public class ListScheduledTasksTool implements ToolExecutor {

    private static final int DEFAULT_LIMIT = 20;
    private static final Set<String> STATUSES = Set.of("ACTIVE", "PAUSED", "COMPLETED");

    private final ScheduledTaskService scheduledTaskService;

    @Override
    public @NonNull ToolExecuteResult execute(ToolExecution toolExecution) {
        ToolExecuteResult unattended = UnattendedGuard.reject(toolExecution.getAttributes(), "查询定时任务");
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
            throw new ToolArgumentException("不支持的状态: " + raw + "，可选 ACTIVE / PAUSED / COMPLETED");
        }
        return normalized;
    }

    private static String render(List<ScheduledTaskVO> tasks, int limit) {
        if (tasks.isEmpty()) {
            return "当前没有定时任务。";
        }
        StringBuilder text = new StringBuilder("共 ").append(tasks.size()).append(" 个定时任务");
        if (tasks.size() > limit) {
            text.append("，以下只列前 ").append(limit).append(" 个");
        }
        text.append("：");
        tasks.stream().limit(limit).forEach(task -> text.append("\n- ").append(describe(task)));
        return text.toString();
    }

    private static String describe(ScheduledTaskVO task) {
        StringBuilder line = new StringBuilder("#").append(task.getId());
        if (task.getTitle() != null && !task.getTitle().isBlank()) {
            line.append("「").append(task.getTitle()).append("」");
        }
        line.append(" 调度=").append(describeSchedule(task));
        line.append(" 状态=").append(statusLabel(task.getStatus()));
        if ("ACTIVE".equals(task.getStatus())) {
            line.append(" 下次触发=").append(formatTime(task.getNextRunAt(), task.getTimezone()));
        }
        if (task.getTargetSuccessCount() != null) {
            line.append(" 进度=").append(task.getSuccessCount()).append("/").append(task.getTargetSuccessCount());
        }
        return line.toString();
    }

    private static String describeSchedule(ScheduledTaskVO task) {
        if ("CRON".equals(task.getScheduleType())) {
            return "cron " + task.getCronExpression() + "（" + task.getTimezone() + "）";
        }
        Long intervalMs = task.getIntervalMs();
        if (intervalMs == null) {
            return "每 未知间隔";
        }
        long minutes = TimeUnit.MILLISECONDS.toMinutes(intervalMs);
        return "每 " + (minutes % (24 * 60) == 0 ? minutes / (24 * 60) + " 天"
                : minutes % 60 == 0 ? minutes / 60 + " 小时" : minutes + " 分钟");
    }

    private static String statusLabel(String status) {
        return switch (status == null ? "" : status) {
            case "ACTIVE" -> "在跑";
            case "PAUSED" -> "已暂停";
            case "COMPLETED" -> "已结束";
            default -> status;
        };
    }

    private static String formatTime(Instant instant, String timezone) {
        if (instant == null) {
            return "无";
        }
        ZoneId zone = timezone == null || timezone.isBlank() ? ZoneId.systemDefault() : ZoneId.of(timezone);
        return DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").format(instant.atZone(zone));
    }
}
