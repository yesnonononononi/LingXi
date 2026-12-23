package com.summit.dp.workflow.infrastructure.tools.scheduled;

import com.summit.core.anno.Tool;
import com.summit.core.tool.ConcurrentPolicy;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.core.tool.ToolExecutor;
import com.summit.dp.execution.UnattendedGuard;
import com.summit.dp.session.application.service.SessionService;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.vo.SessionVO;
import com.summit.dp.tools.application.port.ToolCatalog;
import com.summit.dp.shared.model.AgentPermissionMode;
import com.summit.dp.workflow.application.scheduled.ScheduledTaskCommand;
import com.summit.dp.workflow.application.scheduled.ScheduledTaskService;
import com.summit.dp.workflow.application.scheduled.ScheduledTaskVO;
import com.summit.dp.workflow.infrastructure.harness.ExecutionIdentity;
import com.summit.dp.workflow.infrastructure.tools.arguments.CreateScheduledTaskArgument;
import com.summit.dp.workflow.infrastructure.tools.arguments.ToolArgumentReader;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 建立无人值守周期任务：把用户「每 30 分钟跑一次」「每天 9 点」的口头需求落成一条定时任务。
 *
 * <p><b>只在用户明确要求时调用</b>：一次调用会产生一个会自己跑起来的执行体，猜错的代价是
 * 用户看到一个没让他建的任务在后台按既定节奏烧模型额度。</p>
 *
 * <p><b>不接受的参数</b>：权限档位、模型、Agent、工作区。前三者由当前会话继承（让模型自选无人值守
 * 任务的权限等于给它自己提权），模型沿用全局默认。会话处于「逐条命令审批」档位时，任务侧无法
 * 逐条弹窗，固定降级为<b>工作区读写免审批</b>并在回执里要求模型转告用户。</p>
 *
 * <p>参数校验只做「调度参数换算」这一层：业务校验（指令非空、间隔下限、cron 语法、目标次数）
 * 全部由 {@link ScheduledTaskService} 权威判定，工具不复制第二份口径。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
@Tool(
    id = ToolCatalog.CREATE_SCHEDULED_TASK,
    name = ToolCatalog.CREATE_SCHEDULED_TASK,
    executor = CreateScheduledTaskTool.class,
    description = """
        Create a recurring unattended task that runs a prompt on a schedule.
        Call this ONLY when the user explicitly asks for something to run on a schedule, repeat periodically,
        or run at a fixed time of day. Never create one on your own initiative.
        scheduleType FIXED_INTERVAL uses interval (next run = previous finish + interval);
        scheduleType CRON uses a 5-field expression (minute hour day month weekday).
        Seconds are not supported: the minimum granularity is one minute.
        The task runs unattended: it inherits this session's agent and workspace, cannot ask questions and
        cannot request approval. A per-command-approval session is downgraded to workspace read/write without
        approval, so tell the user when that happens.
        The task does NOT see this conversation: inputText must be a self-contained instruction.
        Call list_scheduled_tasks first to avoid duplicates, and state the schedule in plain words afterwards.
        """,
    parametersJsonSchema = """
        {
          "type": "object",
          "properties": {
            "title": {
              "type": "string",
              "description": "Task name, optional; if omitted, the UI uses the beginning of inputText."
            },
            "inputText": {
              "type": "string",
              "description": "Full instruction sent to the Agent on each trigger. The task cannot see this conversation and must be self-contained."
            },
            "scheduleType": {
              "type": "string",
              "enum": ["FIXED_INTERVAL", "CRON"],
              "description": "Schedule type. Use interval for FIXED_INTERVAL and cronExpression for CRON. If omitted and cronExpression is provided, defaults to CRON."
            },
            "interval": {
              "type": "object",
              "description": "Used for FIXED_INTERVAL only: fixed interval duration with separate value and unit.",
              "properties": {
                "value": {
                  "type": "integer",
                  "minimum": 1,
                  "description": "Interval value, e.g. 30 for every 30 minutes."
                },
                "unit": {
                  "type": "string",
                  "enum": ["MINUTE", "HOUR", "DAY"],
                  "description": "Interval unit. Seconds are not supported."
                }
              },
              "required": ["value", "unit"],
              "additionalProperties": false
            },
            "cronExpression": {
              "type": "string",
              "description": "Used for CRON only: 5-field expression (minute hour day month weekday), e.g. 0 9 * * * for daily at 09:00 or 30 * * * * for minute 30 of every hour. Seconds are not supported."
            },
            "timezone": {
              "type": "string",
              "description": "IANA timezone for cron (e.g. Asia/Shanghai). Defaults to the runtime timezone if omitted."
            },
            "targetSuccessCount": {
              "type": "integer",
              "minimum": 0,
              "description": "Auto-complete the task after this many cumulative successful runs; 0 or omitted means unlimited."
            },
            "maxConsecutiveRetries": {
              "type": "integer",
              "minimum": 0,
              "description": "Maximum consecutive retries after a failed run; defaults to 0 (no retries, wait for next cycle)."
            },
            "retryIntervalPercent": {
              "type": "integer",
              "minimum": 1,
              "maximum": 100,
              "description": "Retry window percentage (1-100) for FIXED_INTERVAL tasks, defaults to 10. Ignored for CRON tasks (fixed 60s window)."
            },
            "runImmediately": {
              "type": "boolean",
              "description": "Run once immediately after saving. Set to true only when the user explicitly asks to run it right away."
            }
          },
          "required": ["inputText", "scheduleType"],
          "additionalProperties": false
        }
        """,
    concurrentPolicy = ConcurrentPolicy.CONCURRENT,
    hasSideEffects = true,
    maxOutput = 3_000,
    timeout = 8_000L)
public class CreateScheduledTaskTool implements ToolExecutor {

    private final ScheduledTaskService scheduledTaskService;
    private final SessionService sessionService;

    @Override
    public @NonNull ToolExecuteResult execute(ToolExecution toolExecution) {
        ToolExecuteResult unattended = UnattendedGuard.reject(toolExecution.getAttributes(), "creating scheduled tasks");
        if (unattended != null) {
            return unattended;
        }
        try {
            CreateScheduledTaskArgument argument = ToolArgumentReader.read(
                    toolExecution.getArgs(), CreateScheduledTaskArgument.class);
            SessionVO session = currentSession(toolExecution);
            PermissionChoice permission = resolvePermission(toolExecution.getAttributes());
            ScheduledTaskVO task = scheduledTaskService.create(toCommand(argument, session, permission));
            return ToolExecuteResult.success(renderReceipt(task, permission));
        } catch (ClientException rejected) {
            log.info("创建定时任务被拒绝: reason={}", rejected.getMessage());
            return ToolExecuteResult.err(rejected.getMessage());
        }
    }

    private SessionVO currentSession(ToolExecution toolExecution) {
        long sessionId = ExecutionIdentity.sessionId(toolExecution);
        SessionVO session = sessionService.findById(sessionId).getData();
        if (session == null) {
            throw new ClientException("Session does not exist: " + sessionId);
        }
        return session;
    }

    private static ScheduledTaskCommand toCommand(CreateScheduledTaskArgument argument, SessionVO session,
                                                  PermissionChoice permission) {
        String scheduleType = ScheduledTaskToolSupport.inferScheduleType(
                argument.getScheduleType(), argument.getCronExpression());
        boolean cron = ScheduledTaskToolSupport.CRON.equals(scheduleType);
        return new ScheduledTaskCommand(
                argument.getTitle(),
                argument.getInputText(),
                // 模型留空即沿用全局默认：会话不记录本轮模型，工具不替用户锁定一个。
                null,
                session.getAgentId(),
                session.getCwd(),
                permission.mode().name(),
                scheduleType,
                cron ? null : ScheduledTaskToolSupport.intervalMillis(argument.getInterval()),
                cron ? argument.getCronExpression() : null,
                cron ? argument.getTimezone() : null,
                argument.getRetryIntervalPercent(),
                argument.getTargetSuccessCount(),
                argument.getMaxConsecutiveRetries(),
                argument.getRunImmediately());
    }

    /**
     * 会话档位落到任务档位：逐条命令审批在无人值守下无人应答，固定降级为工作区读写免审批。
     * 其余档位原样继承 —— 用户在该会话已授权到什么程度，任务就延续到什么程度。
     */
    private static PermissionChoice resolvePermission(Map<String, Object> attributes) {
        AgentPermissionMode sessionMode = AgentPermissionMode.from(attributes);
        if (sessionMode == AgentPermissionMode.APPROVAL_REQUIRED) {
            return new PermissionChoice(AgentPermissionMode.DELEGATED_APPROVAL, true);
        }
        return new PermissionChoice(sessionMode, false);
    }

    private static String renderReceipt(ScheduledTaskVO task, PermissionChoice permission) {
        StringBuilder text = new StringBuilder("Created scheduled task #").append(task.getId());
        if (ScheduledTaskToolSupport.hasText(task.getTitle())) {
            text.append(" \"").append(task.getTitle()).append("\"");
        }
        text.append("; ").append(ScheduledTaskToolSupport.describePlan(task));
        text.append("; permissionMode=").append(permissionLabel(task.getPermissionMode()));
        if (permission.downgraded()) {
            text.append(" (per-command approval cannot run unattended and was downgraded to workspace read/write without approval; inform the user)");
        }
        if ("COMPLETED".equals(task.getStatus())) {
            text.append("; this expression has no future trigger times, so the task completed immediately upon creation");
        }
        text.append(". The task can be viewed, paused, or edited in the top-bar Scheduled Tasks panel.");
        return text.toString();
    }

    private static String permissionLabel(String mode) {
        return switch (mode == null ? "" : mode) {
            case "DELEGATED_APPROVAL" -> "Workspace Read/Write (no approval)";
            case "FULL_ACCESS" -> "Full Access";
            default -> "Read-Only";
        };
    }

    /** 本次落库的权限档位，以及是否发生了「逐条审批 → 免审批」的降级。 */
    private record PermissionChoice(AgentPermissionMode mode, boolean downgraded) {
    }
}
