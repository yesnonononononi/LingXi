package com.summit.dp.workflow.infrastructure.stream;

import com.summit.core.conversation.event.Event;
import com.summit.dp.remote.application.RemoteCredentialResolver;
import com.summit.dp.workflow.application.session.SessionEventMapper;
import com.summit.dp.workflow.application.session.contract.StreamEnvelope;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 统一会话 SSE 传输通道：接入 {@code EventTransportHub} 自动扇出，
 * 向 {@code GET /sessions/{id}/events} 订阅者推送标准 {@link StreamEnvelope} 帧。
 */
@Slf4j
@Component
public class UnifiedSessionSseTransport extends AbstractEventTransport<SseEmitter> {

    private static final long HEARTBEAT_INTERVAL_SECONDS = 30;
    private static final String EVENT_ENVELOPE = "envelope";
    private static final String EVENT_READY = "READY";
    private static final String EVENT_HEARTBEAT = "HEARTBEAT";

    private final SessionEventMapper mapper;
    private final ScheduledExecutorService heartbeatScheduler =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "session-sse-heartbeat");
                t.setDaemon(true);
                return t;
            });

    public UnifiedSessionSseTransport(SessionEventMapper mapper) {
        this.mapper = mapper;
        heartbeatScheduler.scheduleWithFixedDelay(this::heartbeat,
                HEARTBEAT_INTERVAL_SECONDS, HEARTBEAT_INTERVAL_SECONDS, TimeUnit.SECONDS);
    }

    @EventListener(ContextClosedEvent.class)
    public void onContextClosed() {
        closeAll();
    }

    @PreDestroy
    public void close() {
        closeAll();
        heartbeatScheduler.shutdownNow();
    }

    /** 建立会话级统一 SSE 长连接，注册完成后立即发送 {@code READY}。 */
    public SseEmitter connect(long rootSessionId) {
        SseEmitter emitter = new SseEmitter(0L);
        if (!register(rootSessionId, emitter)) {
            closeQuietly(emitter);
            return emitter;
        }
        emitter.onCompletion(() -> remove(rootSessionId, emitter));
        emitter.onTimeout(() -> {
            remove(rootSessionId, emitter);
            emitter.complete();
        });
        emitter.onError(e -> remove(rootSessionId, emitter));
        sendSignal(emitter, EVENT_READY, Map.of("sessionId", Long.toString(rootSessionId)));
        return emitter;
    }

    @Override
    public void publish(long rootSessionId, Event event) {
        StreamEnvelope envelope = mapper.mapEvent(rootSessionId, event);
        if (envelope != null) {
            dispatch(rootSessionId, EVENT_ENVELOPE, envelope);
        }
    }

    @Override
    public void publishBusiness(long rootSessionId, String eventName, Object payload) {
        StreamEnvelope envelope = mapper.mapBusiness(rootSessionId, eventName, payload);
        if (envelope != null) {
            dispatch(rootSessionId, EVENT_ENVELOPE, envelope);
        }
    }

    @Override
    protected void write(SseEmitter emitter, String eventName, Object data) throws Exception {
        emitter.send(SseEmitter.event().name(eventName).data(data));
    }

    @Override
    protected String deviceIdOf(SseEmitter emitter) {
        return RemoteCredentialResolver.currentDeviceId();
    }

    @Override
    protected void onWriteFailure(SseEmitter emitter, Exception cause) {
        try {
            emitter.completeWithError(cause);
        } catch (Exception ignored) {
            // 写失败已摘流，收尾异常忽略。
        }
    }

    @Override
    protected void closeQuietly(SseEmitter emitter) {
        if (emitter == null) {
            return;
        }
        try {
            emitter.complete();
        } catch (RuntimeException failure) {
            log.debug("关闭统一会话 SSE 流失败: error={}", causeSummary(failure));
        }
    }

    private void heartbeat() {
        dispatchToAll(EVENT_HEARTBEAT, Map.of("timestamp", System.currentTimeMillis()));
    }

    private void sendSignal(SseEmitter emitter, String eventName, Object data) {
        try {
            emitter.send(SseEmitter.event().name(eventName).data(data));
        } catch (Exception e) {
            log.debug("统一会话 SSE 信号发送失败: event={}, error={}", eventName, causeSummary(e));
            closeQuietly(emitter);
        }
    }
}
