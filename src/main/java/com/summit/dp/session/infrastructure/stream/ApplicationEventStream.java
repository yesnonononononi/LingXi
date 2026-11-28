package com.summit.dp.session.infrastructure.stream;

import com.summit.dp.session.application.service.SessionStateChanged;
import com.summit.dp.shared.event.ScheduledTaskChangedEvent;
import com.summit.dp.shared.event.ScheduledTaskNotificationEvent;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/** 应用连接独立于会话订阅，切换会话不会中断侧栏状态。 */
@Slf4j
@Component
public class ApplicationEventStream {
    private final Set<SseEmitter> connections = ConcurrentHashMap.newKeySet();
    /**
     * 停机标记：由 {@link #onContextClosed()} 或 {@link #shutdown()} 置位，进程退出期间不再清除；
     * 置位后拒绝登记新连接并立即收尾，防止停机窗口内新建的 SSE 连接再次卡住 Tomcat 优雅停机。
     */
    private final AtomicBoolean shuttingDown = new AtomicBoolean(false);

    public SseEmitter connect() {
        SseEmitter emitter = newEmitter();
        if (shuttingDown.get()) {
            completeQuietly(emitter);
            return emitter;
        }
        emitter.onCompletion(() -> connections.remove(emitter));
        emitter.onTimeout(() -> close(emitter));
        emitter.onError(error -> close(emitter));

        // 先注册再发就绪信号，客户端同步快照期间的迁移才不会漏掉。
        connections.add(emitter);
        if (shuttingDown.get()) {
            connections.remove(emitter);
            completeQuietly(emitter);
            return emitter;
        }
        send(emitter, "APPLICATION_READY", Map.of());

        return emitter;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onSessionStateChanged(SessionStateChanged event) {
        for (SseEmitter emitter : connections) {
            send(emitter, "SESSION_STATE", event.session());
        }
    }

    /** 推送定时任务生命周期通知给所有活跃应用流，不依赖前端当前停在哪个会话。 */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onScheduledTaskNotification(ScheduledTaskNotificationEvent event) {
        if (event == null) {
            return;
        }
        for (SseEmitter emitter : connections) {
            send(emitter, "SCHEDULED_TASK", event);
        }
    }

    /** 任务定义被创建/编辑/启停/删除后推送：打开的定时任务面板据此重新取列表。 */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onScheduledTaskChanged(ScheduledTaskChangedEvent event) {
        if (event == null) {
            return;
        }
        for (SseEmitter emitter : connections) {
            send(emitter, "SCHEDULED_TASK_CHANGED", event);
        }
    }

    @Scheduled(fixedDelay = 15000)
    public void heartbeat() {
        for (SseEmitter emitter : connections) {
            send(emitter, "HEARTBEAT", Map.of());
        }
    }

    private void send(SseEmitter emitter, String name, Object data) {
        try {
            synchronized (emitter) {
                emitter.send(SseEmitter.event().name(name).data(data));
            }
        } catch (IOException | IllegalStateException error) {
            log.debug("关闭应用事件连接: error={}", error.getMessage());
            close(emitter);
        }
    }

    private void close(SseEmitter emitter) {
        connections.remove(emitter);
        completeQuietly(emitter);
    }

    /** 容器关闭初期（早于 WebServer 优雅停机）主动收尾所有活跃应用事件流，防止长连接拖死停机。 */
    @EventListener(ContextClosedEvent.class)
    public void onContextClosed() {
        closeActiveStreams();
    }

    @PreDestroy
    public void shutdown() {
        closeActiveStreams();
    }

    private void closeActiveStreams() {
        shuttingDown.set(true);
        List<SseEmitter> active = List.copyOf(connections);
        connections.clear();
        active.forEach(this::completeQuietly);
    }

    private void completeQuietly(SseEmitter emitter) {
        if (emitter == null) {
            return;
        }
        try {
            emitter.complete();
        } catch (RuntimeException failure) {
            log.debug("关闭应用事件连接失败: error={}", failure.getMessage());
        }
    }

    protected SseEmitter newEmitter() {
        return new SseEmitter(0L);
    }
}
