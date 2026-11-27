package com.summit.dp.shared.event;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import com.summit.dp.shared.config.PlainLongSerializer;

import java.time.Instant;

/**
 * 定时任务执行通知事件：经由应用级全局 SSE 推送给全部活跃客户端。
 *
 * <p>位于 {@code shared.event} 避免 {@code session} 模块反向依赖 {@code workflow}。</p>
 *
 * @param eventId     幂等事件标识（{@code taskId:executionId:phase}）
 * @param taskId      定时任务 ID
 * @param taskTitle   定时任务展示名称
 * @param sessionId   本次触发对应的会话 ID（用于前端点击跳转审计）
 * @param executionId 本次执行的框架 ID
 * @param phase       阶段：{@code STARTED} / {@code SUCCEEDED} / {@code FAILED} / {@code RETRY_SCHEDULED} / {@code CANCELLED}
 * @param summary     结果或错误摘要
 * @param nextRunAt   下次计划触发时间（UTC，可空）
 * @param timestamp   事件生成时间（UTC）
 */
public record ScheduledTaskNotificationEvent(
        String eventId,
        @JsonSerialize(using = ToStringSerializer.class) Long taskId,
        String taskTitle,
        @JsonSerialize(using = ToStringSerializer.class) Long sessionId,
        String executionId,
        String phase,
        String summary,
        Instant nextRunAt,
        @JsonSerialize(using = PlainLongSerializer.class) long timestamp
) {
}
