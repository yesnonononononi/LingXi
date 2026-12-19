package com.summit.dp.workflow.application.session.contract;

import java.time.Instant;

/**
 * 统一 SSE 事件信封：携带单调递增 {@code seq}、会话与轮次归属以及具体事件载荷。
 */
public record StreamEnvelope(
        long seq,
        String sessionId,
        String turnId,
        Instant timestamp,
        StreamEvent event
) {
}
