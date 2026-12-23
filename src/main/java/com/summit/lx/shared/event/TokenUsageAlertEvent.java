package com.summit.lx.shared.event;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.summit.lx.shared.config.PlainLongSerializer;

/**
 * 单日 Token 用量超限提醒事件：经由应用级全局 SSE 推送给全部活跃客户端。
 *
 * <p>位于 {@code shared.event} 避免 {@code session} 模块反向依赖 {@code stats}（
 * {@code ApplicationEventStream} 在 session 模块，与 {@link ScheduledTaskNotificationEvent} 同一套路）。</p>
 *
 * @param eventId           幂等事件标识（{@code token-alert:statDay:thresholdTokens}）
 * @param statDay           触发提醒的本地日（按生效业务时区切天，{@code yyyy-MM-dd}）
 * @param todayTokens       当日已用 token（按生效的自动化口径与业务时区计算）
 * @param thresholdTokens   当日阈值
 * @param includeAutomation 计算 {@code todayTokens} 时是否计入了定时任务与子代理
 * @param timestamp         事件生成时间（epoch 毫秒）
 */
public record TokenUsageAlertEvent(
        String eventId,
        String statDay,
        @JsonSerialize(using = PlainLongSerializer.class) long todayTokens,
        @JsonSerialize(using = PlainLongSerializer.class) long thresholdTokens,
        boolean includeAutomation,
        @JsonSerialize(using = PlainLongSerializer.class) long timestamp
) {
}
