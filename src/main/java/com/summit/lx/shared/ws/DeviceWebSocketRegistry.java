package com.summit.lx.shared.ws;

import com.summit.lx.remote.application.RemoteCredentialResolver;
import com.summit.lx.remote.application.RemoteDeviceRevoked;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketSession;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 全站 WebSocket 设备连接注册表。
 *
 * <p>集中按 {@code deviceId} 追踪活跃连接及其资源收尾回调，统一处理设备撤销与容器停机断连。</p>
 */
@Slf4j
@Component
public class DeviceWebSocketRegistry {

    private final Map<WebSocketSession, Entry> entriesBySession = new ConcurrentHashMap<>();
    private final Map<String, Set<WebSocketSession>> sessionsByDevice = new ConcurrentHashMap<>();
    private final AtomicBoolean shuttingDown = new AtomicBoolean(false);

    /**
     * 登记一条活跃连接及其被强行摘除时的清理回调。
     *
     * @param session 已建立的 WebSocket 会话
     * @param onEvict 设备撤销或停机摘除时执行的一次性收尾逻辑
     * @return {@code true} 表示登记成功；容器停机中返回 {@code false}
     */
    public boolean register(WebSocketSession session, Runnable onEvict) {
        if (session == null || shuttingDown.get()) {
            return false;
        }
        String deviceId = deviceIdOf(session);
        Entry entry = new Entry(session, deviceId, onEvict);
        entriesBySession.put(session, entry);
        if (deviceId != null) {
            sessionsByDevice.compute(deviceId, (ignored, existing) -> {
                Set<WebSocketSession> set = existing == null ? new CopyOnWriteArraySet<>() : existing;
                set.add(session);
                return set;
            });
        }
        if (shuttingDown.get()) {
            unregister(session);
            return false;
        }
        return true;
    }

    /** 注销一条已关闭的连接（幂等）。 */
    public void unregister(WebSocketSession session) {
        if (session == null) {
            return;
        }
        Entry removed = entriesBySession.remove(session);
        if (removed == null || removed.deviceId() == null) {
            return;
        }
        sessionsByDevice.computeIfPresent(removed.deviceId(), (ignored, existing) -> {
            existing.remove(session);
            return existing.isEmpty() ? null : existing;
        });
    }

    /** 是否已进入停机收尾阶段。 */
    public boolean isShuttingDown() {
        return shuttingDown.get();
    }

    /** 当前已登记的连接总数。 */
    public int activeCount() {
        return entriesBySession.size();
    }

    /** 监听设备撤销事件，就地断开并清理该设备的全部活跃连接。 */
    @EventListener
    public void onDeviceRevoked(RemoteDeviceRevoked event) {
        if (event == null || event.deviceId() == null || event.deviceId().isBlank()) {
            return;
        }
        Set<WebSocketSession> doomed = sessionsByDevice.remove(event.deviceId());
        if (doomed == null || doomed.isEmpty()) {
            return;
        }
        for (WebSocketSession session : doomed) {
            Entry entry = entriesBySession.remove(session);
            if (entry != null) {
                evictQuietly(entry);
            }
        }
        log.info("设备已撤销，断开其 {} 条 WebSocket 连接: deviceId={}", doomed.size(), event.deviceId());
    }

    /** 容器关闭时先行置位停机标记并清理全部连接。 */
    @EventListener(ContextClosedEvent.class)
    public void onContextClosed() {
        closeAll();
    }

    @PreDestroy
    public void closeAll() {
        shuttingDown.set(true);
        List<Entry> snapshot = new ArrayList<>(entriesBySession.values());
        entriesBySession.clear();
        sessionsByDevice.clear();
        for (Entry entry : snapshot) {
            evictQuietly(entry);
        }
    }

    private void evictQuietly(Entry entry) {
        if (entry.onEvict() != null) {
            try {
                entry.onEvict().run();
            } catch (Exception e) {
                log.debug("WebSocket 摘除回调执行失败: session={}, error={}",
                        entry.session().getId(), e.getMessage());
            }
        }
        try {
            if (entry.session().isOpen()) {
                entry.session().close();
            }
        } catch (Exception e) {
            log.debug("关闭 WebSocket 会话失败: session={}, error={}",
                    entry.session().getId(), e.getMessage());
        }
    }

    private static String deviceIdOf(WebSocketSession session) {
        Object value = session.getAttributes().get(RemoteCredentialResolver.DEVICE_ID_ATTRIBUTE);
        return value instanceof String deviceId && !deviceId.isBlank() ? deviceId : null;
    }

    private record Entry(WebSocketSession session, String deviceId, Runnable onEvict) {
    }
}
