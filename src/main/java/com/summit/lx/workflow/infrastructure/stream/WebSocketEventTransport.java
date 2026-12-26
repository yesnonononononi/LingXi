package com.summit.lx.workflow.infrastructure.stream;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.conversation.event.Event;
import com.summit.lx.remote.application.RemoteCredentialResolver;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * WebSocket 通道实现：把与 SSE 完全相同的载荷写成 JSON 信封。
 *
 * <p>连接注册表、分桶投递、写失败摘流、停机收尾全部继承自
 * {@link AbstractEventTransport}，本类只解决 WebSocket 特有的三件事：
 * <b>协议信封</b>、<b>发送缓冲</b>、<b>心跳</b>。</p>
 *
 * <h3>为什么需要 JSON 信封</h3>
 * <p>SSE 用 {@code event:} 行承载事件名，WebSocket 是裸文本帧，没有这个概念。
 * 手机端要按事件名分流（正文增量 / 工具块 / 轮次快照），因此统一包成
 * {@code {"event":"X","data":...}}，与 SSE 侧 {@code event:.name(name).data(data)}
 * 表达的语义一一对应。</p>
 *
 * <h3>为什么要发送缓冲</h3>
 * <p>SSE 的 {@code emitter.send} 由容器异步处理，而 WebSocket 的 {@code sendMessage}
 * 是<b>阻塞</b>的：一台网络慢的手机就会把分桶投递线程卡住，进而拖慢同一桶内的其它连接。
 * {@link ConcurrentWebSocketSessionDecorator} 把超限发送直接判失败（走既有摘流语义），
 * 从而把「慢消费者」隔离成该连接自身的问题，不外溢到兄弟连接。</p>
 *
 * <h3>心跳为什么与 SSE 分号独立</h3>
 * <p>SSE 心跳是 30 秒一帧的应用层命名事件，为的是让前端能观测到连接健康度。
 * WebSocket 则用应用层 {@code PING} 帧加更短周期：原生 ping 在多级代理后常被吞，
 * 应用层帧才能同时被 JS 客户端收到并用于实测往返。两者调度器分开，互不干扰。</p>
 */
@Slf4j
@Component
public class WebSocketEventTransport extends AbstractEventTransport<WebSocketSession> {

    /** 应用层心跳事件名：手机端据此判断链路存活，并回写实测延迟。 */
    public static final String HEARTBEAT_EVENT = "HEARTBEAT";

    /** 就绪事件名：与 SSE 的 READY 对齐，客户端收到后才认为可以提交发送。 */
    public static final String READY_EVENT = "READY";

    /** 心跳周期。比 SSE 更短：WS 是主通道，需要更快发现半开连接。 */
    private static final long HEARTBEAT_INTERVAL_SECONDS = 20;

    /** 单连接发送超时：超过即判该连接不可用并摘流，避免阻塞兄弟连接。 */
    private static final int SEND_TIME_LIMIT_MILLIS = 5_000;

    /** 单连接待发缓冲上限：慢消费者最多积压这么多字节，超出即摘流。 */
    private static final int SEND_BUFFER_SIZE_LIMIT = 512 * 1024;

    private final ObjectMapper objectMapper;

    /** 连接 → 装饰后的会话：发送缓冲与超时保护都由装饰器承担。 */
    private final Map<WebSocketSession, WebSocketSession> decorated = new ConcurrentHashMap<>();

    private final ScheduledExecutorService heartbeatScheduler =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "ws-heartbeat");
                t.setDaemon(true);
                return t;
            });

    public WebSocketEventTransport(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        heartbeatScheduler.scheduleWithFixedDelay(this::heartbeat,
                HEARTBEAT_INTERVAL_SECONDS, HEARTBEAT_INTERVAL_SECONDS, TimeUnit.SECONDS);
    }

    /**
     * 登记一条已完成握手的连接，并立即下发就绪帧。
     *
     * <p>顺序与 SSE 一致：<b>先登记再发就绪</b>。客户端收到就绪即代表本连接已在桶里，
     * 「等就绪再提交发送」的正确性建立在这个顺序上。</p>
     *
     * @param rootSessionId 根会话 ID
     * @param session       握手成功的连接
     * @return {@code true} 表示登记成功
     */
    public boolean attach(long rootSessionId, WebSocketSession session) {
        WebSocketSession buffered = new ConcurrentWebSocketSessionDecorator(
                session, SEND_TIME_LIMIT_MILLIS, SEND_BUFFER_SIZE_LIMIT);
        decorated.put(session, buffered);
        if (!register(rootSessionId, session)) {
            decorated.remove(session);
            closeQuietly(session);
            return false;
        }
        try {
            write(session, READY_EVENT, Map.of("rootSessionId", Long.toString(rootSessionId)));
        } catch (Exception e) {
            log.debug("就绪帧下发失败，摘除该连接: rootSessionId={}, error={}",
                    rootSessionId, causeSummary(e));
            remove(rootSessionId, session);
            onWriteFailure(session, e);
            return false;
        }
        log.info("建立 WS 连接: rootSessionId={}, total={}", rootSessionId, connectedCount());
        return true;
    }

    /**
     * 连接关闭时摘流。由握手处理器在 {@code afterConnectionClosed} 调用。
     *
     * @param rootSessionId 根会话 ID
     * @param session       已关闭连接
     */
    public void detach(long rootSessionId, WebSocketSession session) {
        remove(rootSessionId, session);
        decorated.remove(session);
        log.info("结束 WS 连接: rootSessionId={}, total={}", rootSessionId, connectedCount());
    }

    /** 应用层心跳：周期性向全部连接发一帧，写不出去即摘流。 */
    void heartbeat() {
        dispatchToAll(HEARTBEAT_EVENT, Map.of("timestamp", System.currentTimeMillis()));
    }

    @Override
    public void publish(long rootSessionId, Event event) {
        dispatch(rootSessionId, event.type(), event);
    }

    @Override
    public void publishBusiness(long rootSessionId, String eventName, Object payload) {
        if (eventName == null || eventName.isBlank() || payload == null) {
            return;
        }
        dispatch(rootSessionId, eventName, payload);
    }

    /** 写出一个 JSON 信封；失败直接抛出，摘流由基类统一处理。 */    @Override
    protected void write(WebSocketSession session, String eventName, Object data) throws Exception {
        WebSocketSession target = decorated.getOrDefault(session, session);
        if (!target.isOpen()) {
            throw new IllegalStateException("连接已关闭");
        }
        target.sendMessage(new TextMessage(envelope(eventName, data)));
    }

    @Override
    protected void onWriteFailure(WebSocketSession session, Exception cause) {
        decorated.remove(session);
        closeQuietly(session);
    }

    /**
     * 连接所属设备：WS 只在校验通过后的那次握手里有身份，当时就把它写进了会话属性。
     *
     * @param session 已握手的连接
     * @return 设备标识；未写入（例如关闭接入层）时为 {@code null}
     */
    @Override
    protected String deviceIdOf(WebSocketSession session) {
        Object value = session.getAttributes().get(RemoteCredentialResolver.DEVICE_ID_ATTRIBUTE);
        return value instanceof String deviceId && !deviceId.isBlank() ? deviceId : null;
    }

    @Override
    protected void closeQuietly(WebSocketSession session) {
        if (session == null) {
            return;
        }
        decorated.remove(session);
        try {
            session.close();
        } catch (Exception failure) {
            log.debug("关闭 WS 连接失败: error={}", causeSummary(failure));
        }
    }

    @Override
    protected String describe(WebSocketSession session) {
        return session.getId();
    }

    /** 停机：先收尾全部连接，再停心跳调度。 */
    @EventListener(ContextClosedEvent.class)
    public void onContextClosed() {
        closeAll();
    }

    @PreDestroy
    public void close() {
        closeAll();
        decorated.clear();
        heartbeatScheduler.shutdownNow();
    }

    /** 组装与 SSE 侧等价的 JSON 信封：事件名 + 已组装好的载荷。 */
    private String envelope(String eventName, Object data) throws Exception {
        return objectMapper.writeValueAsString(Map.of(
                "event", eventName,
                "data", data));
    }
}
