package com.summit.dp.workflow.infrastructure.tools.scheduled;

import com.summit.dp.workflow.application.scheduled.ScheduledTaskVO;
import com.summit.dp.workflow.infrastructure.tools.arguments.IntervalArgument;
import com.summit.dp.workflow.infrastructure.tools.arguments.ToolArgumentException;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.TimeUnit;

/**
 * 定时任务工具族的共用口径：调度判别码、间隔换算与回执文案只在这里写一份。
 *
 * <p>建、改、查三个工具都要回答「这个任务多久跑一次、下一次什么时候」，各写一份必然漂成三套说法 ——
 * 模型看到的口径不一致时会按推理补全，补出来的往往是错的。</p>
 */
final class ScheduledTaskToolSupport {

    static final String FIXED_INTERVAL = "FIXED_INTERVAL";
    static final String CRON = "CRON";

    private static final DateTimeFormatter MINUTE_PRECISION = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private ScheduledTaskToolSupport() {
    }

    /**
     * 判别码缺省时按「给了 cron 表达式就是 cron」推断，兼容模型漏填判别码。
     *
     * <p>显式给了判别码就只认它：模型把两者都填上时，替它猜哪一边生效会让任务跑到用户没要求的节奏上。</p>
     */
    static String inferScheduleType(String rawType, String cronExpression) {
        if (rawType != null && !rawType.isBlank()) {
            String normalized = rawType.trim().toUpperCase();
            if (!FIXED_INTERVAL.equals(normalized) && !CRON.equals(normalized)) {
                throw new ToolArgumentException("不支持的 scheduleType: " + rawType + "，可选 FIXED_INTERVAL / CRON");
            }
            return normalized;
        }
        return hasText(cronExpression) ? CRON : FIXED_INTERVAL;
    }

    /** 固定间隔换算：单位交给枚举解析，不做模型自己乘毫秒的活儿。 */
    static long intervalMillis(IntervalArgument interval) {
        if (interval == null || interval.getValue() == null) {
            throw new ToolArgumentException(
                    "固定间隔调度必须提供 interval（value + unit，单位可选 MINUTE / HOUR / DAY）");
        }
        int value = interval.getValue();
        if (value <= 0) {
            throw new ToolArgumentException("interval.value 必须大于 0");
        }
        TimeUnit unit = switch (IntervalArgument.Unit.parse(interval.getUnit())) {
            case MINUTE -> TimeUnit.MINUTES;
            case HOUR -> TimeUnit.HOURS;
            case DAY -> TimeUnit.DAYS;
        };
        return unit.toMillis(value);
    }

    /** 调度短句：cron 给表达式与时区，固定间隔给「每 N 分钟」。 */
    static String describeSchedule(ScheduledTaskVO task) {
        if (CRON.equals(task.getScheduleType())) {
            return "cron " + task.getCronExpression() + "（时区 " + task.getTimezone() + "）";
        }
        return "每 " + describeInterval(task.getIntervalMs());
    }

    static String describeInterval(Long intervalMs) {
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

    /** 「调度=…；状态=…；下次触发=…」：任务定义的当前形态，建/改回执共用。 */
    static String describePlan(ScheduledTaskVO task) {
        StringBuilder text = new StringBuilder("调度=").append(describeSchedule(task));
        text.append("；状态=").append(statusLabel(task.getStatus()));
        if ("ACTIVE".equals(task.getStatus())) {
            text.append("；下次触发=").append(formatTime(task.getNextRunAt(), task.getTimezone()));
        }
        if (task.getTargetSuccessCount() != null) {
            text.append("；进度=").append(task.getSuccessCount()).append("/").append(task.getTargetSuccessCount());
        }
        return text.toString();
    }

    static String statusLabel(String status) {
        return switch (status == null ? "" : status) {
            case "ACTIVE" -> "在跑";
            case "PAUSED" -> "已暂停";
            case "COMPLETED" -> "已结束";
            default -> status;
        };
    }

    /** 时间按任务固化的业务时区显示：cron 的「每天 9 点」必须显示成用户所在的 9 点。 */
    static String formatTime(Instant instant, String timezone) {
        if (instant == null) {
            return "无";
        }
        ZoneId zone = timezone == null || timezone.isBlank() ? ZoneId.systemDefault() : ZoneId.of(timezone);
        return MINUTE_PRECISION.format(instant.atZone(zone));
    }

    static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    /**
     * 取必填的 taskId。
     *
     * <p>schema 里的 {@code required} 只是给模型的提示，漏字段仍会发生；直接拆箱会变成一段
     * 「Cannot invoke Long.longValue()」的空指针，模型读不出该怎么修。这里换成可自愈的提示，
     * 且改与删两条链路共用一句，不给同一件事留两种说法。</p>
     */
    static long requireTaskId(Long taskId) {
        if (taskId == null) {
            throw new ToolArgumentException("缺少 taskId，请先用 list_scheduled_tasks 查到真实任务 ID");
        }
        return taskId;
    }
}
