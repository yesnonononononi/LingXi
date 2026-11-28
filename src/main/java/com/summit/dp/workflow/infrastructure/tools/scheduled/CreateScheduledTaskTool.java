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
import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import com.summit.dp.workflow.application.scheduled.ScheduledTaskCommand;
import com.summit.dp.workflow.application.scheduled.ScheduledTaskService;
import com.summit.dp.workflow.application.scheduled.ScheduledTaskVO;
import com.summit.dp.workflow.infrastructure.harness.ExecutionIdentity;
import com.summit.dp.workflow.infrastructure.tools.arguments.CreateScheduledTaskArgument;
import com.summit.dp.workflow.infrastructure.tools.arguments.ToolArgumentException;
import com.summit.dp.workflow.infrastructure.tools.arguments.ToolArgumentReader;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.concurrent.TimeUnit;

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
              "description": "任务名称，可省略；省略时界面取指令前段。"
            },
            "inputText": {
              "type": "string",
              "description": "每次触发时交给 Agent 的完整指令。任务看不到本会话上下文，必须自洽。"
            },
            "scheduleType": {
              "type": "string",
              "enum": ["FIXED_INTERVAL", "CRON"],
              "description": "调度类型。固定间隔用 interval，cron 用 cronExpression。省略时给了 cronExpression 就按 CRON 处理。"
            },
            "interval": {
              "type": "object",
              "description": "仅 FIXED_INTERVAL 使用：固定间隔时长，值与单位分开给。",
              "properties": {
                "value": {
                  "type": "integer",
                  "minimum": 1,
                  "description": "间隔数值，如每 30 分钟就填 30。"
                },
                "unit": {
                  "type": "string",
                  "enum": ["MINUTE", "HOUR", "DAY"],
                  "description": "间隔单位。不支持秒级。"
                }
              },
              "required": ["value", "unit"],
              "additionalProperties": false
            },
            "cronExpression": {
              "type": "string",
              "description": "仅 CRON 使用：5 段表达式（分 时 日 月 周），如 0 9 * * * 表示每天 09:00、30 * * * * 表示每小时第 30 分。不支持秒位。"
            },
            "timezone": {
              "type": "string",
              "description": "cron 的业务时区（IANA 名，如 Asia/Shanghai）。省略则取运行环境时区。"
            },
            "targetSuccessCount": {
              "type": "integer",
              "minimum": 1,
              "description": "累计成功多少次后任务自动结束；省略表示一直跑。"
            },
            "maxConsecutiveRetries": {
              "type": "integer",
              "minimum": 0,
              "description": "单轮失败后最多连续重试几次；省略为 0（不重试，等下一个周期）。"
            },
            "retryIntervalPercent": {
              "type": "integer",
              "minimum": 1,
              "maximum": 100,
              "description": "固定间隔任务的重试窗口百分比（1-100），省略为 10。cron 任务的重试窗口固定 60 秒，此参数不生效。"
            },
            "runImmediately": {
              "type": "boolean",
              "description": "保存后立刻跑一次。仅在用户明确要求「马上先跑一遍」时置 true。"
            }
          },
          "required": ["inputText", "scheduleType"],
          "additionalProperties": false
        }
        """,
    concurrentPolicy = ConcurrentPolicy.ISOLATED_MUTATION,
    maxOutput = 3_000,
    timeout = 8_000L)
public class CreateScheduledTaskTool implements ToolExecutor {

    private static final String FIXED_INTERVAL = "FIXED_INTERVAL";
    private static final String CRON = "CRON";

    private final ScheduledTaskService scheduledTaskService;
    private final SessionService sessionService;

    @Override
    public @NonNull ToolExecuteResult execute(ToolExecution toolExecution) {
        ToolExecuteResult unattended = UnattendedGuard.reject(toolExecution.getAttributes(), "创建定时任务");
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
            throw new ClientException("会话不存在: " + sessionId);
        }
        return session;
    }

    private static ScheduledTaskCommand toCommand(CreateScheduledTaskArgument argument, SessionVO session,
                                                  PermissionChoice permission) {
        String scheduleType = resolveScheduleType(argument);
        boolean cron = CRON.equals(scheduleType);
        return new ScheduledTaskCommand(
                argument.getTitle(),
                argument.getInputText(),
                // 模型留空即沿用全局默认：会话不记录本轮模型，工具不替用户锁定一个。
                null,
                session.getAgentId(),
                session.getWorkspaceId(),
                permission.mode().name(),
                scheduleType,
                cron ? null : intervalMillis(argument.getInterval()),
                cron ? argument.getCronExpression() : null,
                cron ? argument.getTimezone() : null,
                argument.getRetryIntervalPercent(),
                argument.getTargetSuccessCount(),
                argument.getMaxConsecutiveRetries(),
                argument.getRunImmediately());
    }

    /** 判别码缺省时按「给了 cron 表达式就是 cron」推断，兼容模型漏填判别码。 */
    private static String resolveScheduleType(CreateScheduledTaskArgument argument) {
        String raw = argument.getScheduleType();
        if (raw != null && !raw.isBlank()) {
            String normalized = raw.trim().toUpperCase();
            if (!FIXED_INTERVAL.equals(normalized) && !CRON.equals(normalized)) {
                throw new ToolArgumentException("不支持的 scheduleType: " + raw + "，可选 FIXED_INTERVAL / CRON");
            }
            return normalized;
        }
        String cronExpression = argument.getCronExpression();
        return cronExpression == null || cronExpression.isBlank() ? FIXED_INTERVAL : CRON;
    }

    private static long intervalMillis(CreateScheduledTaskArgument.IntervalArgument interval) {
        if (interval == null || interval.getValue() == null) {
            throw new ToolArgumentException(
                    "固定间隔调度必须提供 interval（value + unit，单位可选 MINUTE / HOUR / DAY）");
        }
        int value = interval.getValue();
        if (value <= 0) {
            throw new ToolArgumentException("interval.value 必须大于 0");
        }
        TimeUnit unit = switch (CreateScheduledTaskArgument.IntervalUnit.parse(interval.getUnit())) {
            case MINUTE -> TimeUnit.MINUTES;
            case HOUR -> TimeUnit.HOURS;
            case DAY -> TimeUnit.DAYS;
        };
        return unit.toMillis(value);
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
        StringBuilder text = new StringBuilder("已创建定时任务 #").append(task.getId());
        if (task.getTitle() != null && !task.getTitle().isBlank()) {
            text.append("「").append(task.getTitle()).append("」");
        }
        text.append("；调度=").append(describeSchedule(task));
        text.append("；权限档位=").append(permissionLabel(task.getPermissionMode()));
        if (permission.downgraded()) {
            text.append("（本会话的逐条命令审批在无人值守任务中无法执行，已降级为工作区读写免审批，请告知用户）");
        }
        text.append("；下次触发=").append(formatTime(task.getNextRunAt(), task.getTimezone()));
        if ("COMPLETED".equals(task.getStatus())) {
            text.append("；该表达式已无后续触发点，任务创建即结束");
        }
        text.append("。任务在顶栏「定时任务」面板可查看、暂停或修改。");
        return text.toString();
    }

    private static String describeSchedule(ScheduledTaskVO task) {
        if (CRON.equals(task.getScheduleType())) {
            return "cron " + task.getCronExpression() + "（时区 " + task.getTimezone() + "）";
        }
        return "每 " + describeInterval(task.getIntervalMs());
    }

    private static String describeInterval(Long intervalMs) {
        if (intervalMs == null) {
            return "未知间隔";
        }
        long minutes = TimeUnit.MILLISECONDS.toMinutes(intervalMs);
        if (minutes % (24 * 60) == 0) {
            return minutes / (24 * 60) + " 天";
        }
        if (minutes % 60 == 0) {
            return minutes / 60 + " 小时";
        }
        return minutes + " 分钟";
    }

    private static String permissionLabel(String mode) {
        return switch (mode == null ? "" : mode) {
            case "DELEGATED_APPROVAL" -> "工作区读写（免审批）";
            case "FULL_ACCESS" -> "完全访问";
            default -> "只读";
        };
    }

    private static String formatTime(Instant instant, String timezone) {
        if (instant == null) {
            return "无";
        }
        ZoneId zone = timezone == null || timezone.isBlank() ? ZoneId.systemDefault() : ZoneId.of(timezone);
        return DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").format(instant.atZone(zone));
    }

    /** 本次落库的权限档位，以及是否发生了「逐条审批 → 免审批」的降级。 */
    private record PermissionChoice(AgentPermissionMode mode, boolean downgraded) {
    }
}
