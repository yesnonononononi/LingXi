package com.summit.dp.shared.event;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;

/**
 * 定时任务定义变更事件：任务被创建、编辑、暂停、恢复或删除后推送，让已打开的界面列表自己跟上。
 *
 * <p>为什么需要它：任务既可以在界面里手工维护，也可以由 Agent 通过
 * {@code create_scheduled_task} 建出来。后者发生时用户界面完全不知情，顶栏「定时任务」面板
 * 会一直停在打开那一刻的快照上 —— 用户得关掉再开才能看到 agent 刚建的任务。</p>
 *
 * <p>只推「定义变了」，不推执行进度：执行态变化由 {@link ScheduledTaskNotificationEvent} 负责，
 * 两者分开才不会让 5 秒扫表把变更事件刷成噪音。位于 {@code shared.event} 避免
 * {@code session} 模块反向依赖 {@code workflow}。</p>
 *
 * @param taskId    任务 ID
 * @param action    变更动作：{@code CREATED} / {@code UPDATED} / {@code PAUSED} / {@code RESUMED} / {@code DELETED}
 * @param taskTitle 任务展示名称（删除时为删除前的名字，可空）
 */
public record ScheduledTaskChangedEvent(
        @JsonSerialize(using = ToStringSerializer.class) Long taskId,
        String action,
        String taskTitle
) {

    public static final String CREATED = "CREATED";
    public static final String UPDATED = "UPDATED";
    public static final String PAUSED = "PAUSED";
    public static final String RESUMED = "RESUMED";
    public static final String DELETED = "DELETED";
}
