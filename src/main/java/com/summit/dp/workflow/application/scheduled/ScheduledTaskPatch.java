package com.summit.dp.workflow.application.scheduled;

/**
 * 定时任务的补丁命令：只覆盖给定字段，{@code null} 一律表示「保持现值」。
 *
 * <p>为什么不复用 {@link ScheduledTaskCommand}：那个是整体覆盖语义（界面表单一次提交全部字段），
 * 拿来当补丁会让漏填的字段被清成 {@code null} —— 模型只改个标题，权限档位与调度参数一起被抹掉。
 * 两种语义的空值含义相反，硬塞进同一个载体迟早出错。</p>
 *
 * <p>同样不暴露身份与权限：任务创建时固化，改任务不该改「谁在跑、能改什么」。</p>
 *
 * @param title                 新标题，{@code null} 保持现值
 * @param inputText             新指令，{@code null} 保持现值
 * @param scheduleType          新调度判别码；与间隔/cron 参数一起给才生效
 * @param intervalMs            新固定间隔毫秒；{@code null} 表示不改固定间隔
 * @param cronExpression        新 cron 表达式；给了就切到 cron 调度
 * @param timezone              cron 业务时区；{@code null} 沿用任务原时区
 * @param retryIntervalPercent  重试窗口百分比，{@code null} 保持现值
 * @param targetSuccessCount    目标成功次数；{@code null} 保持现值，{@code 0}（或任何非正数）改为不限次数
 * @param maxConsecutiveRetries 最大连续重试次数，{@code null} 保持现值
 * @param runImmediately        是否立刻跑一次
 */
public record ScheduledTaskPatch(
        String title,
        String inputText,
        String scheduleType,
        Long intervalMs,
        String cronExpression,
        String timezone,
        Integer retryIntervalPercent,
        Integer targetSuccessCount,
        Integer maxConsecutiveRetries,
        Boolean runImmediately
) {
}
