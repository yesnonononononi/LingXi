package com.summit.lx.terminal.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.lx.remote.application.RemoteCredentialResolver;
import com.summit.lx.shared.ws.DeviceWebSocketRegistry;
import com.summit.lx.terminal.application.TerminalOperationException;
import com.summit.lx.terminal.application.TerminalSessionService;
import com.summit.lx.terminal.domain.model.TerminalErrorCode;
import com.summit.lx.terminal.domain.model.TerminalExitInfo;
import com.summit.lx.terminal.domain.model.TerminalSessionSpec;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.AbstractWebSocketHandler;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;

import java.nio.ByteBuffer;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 交互式终端 WebSocket 处理器：Text 帧走控制信令，Binary 帧原样透传 PTY 字节流。
 *
 * <p>一页终端标签对应一条 WebSocket 连接和一个 PTY 进程，连接关闭即销毁进程树。</p>
 */
@Slf4j
@Component
public class TerminalWebSocketHandler extends AbstractWebSocketHandler {

    /** 协议版本号。 */
    static final int PROTOCOL_VERSION = 1;
    /** 上行 Binary 帧硬上限（64KB）。 */
    static final int MAX_STDIN_FRAME_BYTES = 64 * 1024;
    /** 单连接发送超时（毫秒）。 */
    private static final int SEND_TIME_LIMIT_MILLIS = 5_000;
    /** 单连接发送缓冲上限（512KB）。 */
    private static final int SEND_BUFFER_SIZE_LIMIT = 512 * 1024;

    private final TerminalSessionService sessionService;
    private final DeviceWebSocketRegistry deviceRegistry;
    private final ObjectMapper objectMapper;

    private final Map<String, ConnectionState> connections = new ConcurrentHashMap<>();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "terminal-ws-scheduler");
        thread.setDaemon(true);
        return thread;
    });

    public TerminalWebSocketHandler(TerminalSessionService sessionService,
                                    DeviceWebSocketRegistry deviceRegistry,
                                    ObjectMapper objectMapper) {
        this.sessionService = sessionService;
        this.deviceRegistry = deviceRegistry;
        this.objectMapper = objectMapper;
        long heartbeatMillis = Math.max(1_000L, sessionService.properties().heartbeatInterval().toMillis());
        this.scheduler.scheduleWithFixedDelay(this::sendHeartbeats,
                heartbeatMillis, heartbeatMillis, TimeUnit.MILLISECONDS);
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        WebSocketSession buffered = new ConcurrentWebSocketSessionDecorator(
                session, SEND_TIME_LIMIT_MILLIS, SEND_BUFFER_SIZE_LIMIT);
        ConnectionState state = new ConnectionState(session, buffered);
        if (!deviceRegistry.register(session, () -> cleanup(session.getId(), false))) {
            closeSessionQuietly(session, CloseStatus.SERVICE_RESTARTED);
            return;
        }
        connections.put(session.getId(), state);
        long timeoutMillis = Math.max(1_000L, sessionService.properties().openHandshakeTimeout().toMillis());
        state.openTimeout = scheduler.schedule(() -> {
            if (state.handle == null && !state.cleaned.get()) {
                sendError(state, TerminalErrorCode.INVALID_HANDSHAKE, "等待终端 open 握手帧超时");
                cleanupAndClose(state, CloseStatus.POLICY_VIOLATION);
            }
        }, timeoutMillis, TimeUnit.MILLISECONDS);
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        ConnectionState state = connections.get(session.getId());
        if (state == null || state.cleaned.get()) {
            return;
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(message.getPayload());
        } catch (Exception e) {
            sendError(state, TerminalErrorCode.INVALID_FRAME, "控制帧 JSON 解析失败");
            return;
        }
        String type = root.path("type").asText("");
        switch (type) {
            case "open" -> handleOpen(state, root);
            case "resize" -> handleResize(state, root);
            case "ack" -> handleAck(state, root);
            case "pong" -> state.lastPongAt = System.currentTimeMillis();
            case "close" -> cleanupAndClose(state, CloseStatus.NORMAL);
            default -> sendError(state, TerminalErrorCode.INVALID_FRAME, "未知控制帧类型：" + type);
        }
    }

    @Override
    protected void handleBinaryMessage(WebSocketSession session, BinaryMessage message) {
        ConnectionState state = connections.get(session.getId());
        if (state == null || state.cleaned.get()) {
            return;
        }
        TerminalSessionService.TerminalSessionHandle handle = state.handle;
        if (handle == null) {
            sendError(state, TerminalErrorCode.SESSION_NOT_OPEN, "终端会话尚未完成 open 握手");
            return;
        }
        ByteBuffer payload = message.getPayload();
        int length = payload.remaining();
        if (length > MAX_STDIN_FRAME_BYTES) {
            sendError(state, TerminalErrorCode.INVALID_FRAME, "输入帧超过 64KB 上限");
            return;
        }
        if (length == 0) {
            return;
        }
        byte[] bytes = new byte[length];
        payload.get(bytes);
        try {
            handle.write(bytes);
        } catch (Exception e) {
            log.debug("写入终端 stdin 失败: sessionId={}, error={}", handle.sessionId(), e.getMessage());
            cleanupAndClose(state, CloseStatus.SERVER_ERROR);
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        cleanup(session.getId(), true);
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        log.debug("终端 WS 传输错误: session={}, error={}", session.getId(), exception.getMessage());
        ConnectionState state = connections.get(session.getId());
        if (state != null) {
            cleanupAndClose(state, CloseStatus.SERVER_ERROR);
        } else {
            cleanup(session.getId(), true);
            closeSessionQuietly(session, CloseStatus.SERVER_ERROR);
        }
    }

    private void handleOpen(ConnectionState state, JsonNode root) {
        if (state.handle != null) {
            sendError(state, TerminalErrorCode.INVALID_HANDSHAKE, "终端会话已开启，禁止重复 open");
            return;
        }
        int version = root.path("v").asInt(0);
        if (version != PROTOCOL_VERSION) {
            sendError(state, TerminalErrorCode.INVALID_HANDSHAKE, "不支持的终端协议版本：" + version);
            cleanupAndClose(state, CloseStatus.POLICY_VIOLATION);
            return;
        }
        state.cancelOpenTimeout();
        TerminalSessionSpec spec = new TerminalSessionSpec(
                root.path("shell").asText(""),
                root.path("cols").asInt(TerminalSessionSpec.DEFAULT_COLS),
                root.path("rows").asInt(TerminalSessionSpec.DEFAULT_ROWS),
                root.path("cwd").asText("")
        );
        String deviceId = deviceIdOf(state.rawSession);
        try {
            TerminalSessionService.TerminalSessionHandle handle = sessionService.open(
                    deviceId, spec, new SessionOutputBridge(state));
            if (state.cleaned.get()) {
                handle.close();
                return;
            }
            state.handle = handle;
            Map<String, Object> opened = new LinkedHashMap<>();
            opened.put("type", "opened");
            opened.put("v", PROTOCOL_VERSION);
            opened.put("sessionId", handle.sessionId());
            opened.put("shell", handle.shell().kind());
            opened.put("shellLabel", handle.shell().label());
            opened.put("shellPath", handle.shell().path());
            opened.put("pid", handle.pid());
            opened.put("cols", handle.cols());
            opened.put("rows", handle.rows());
            opened.put("flowWindow", handle.flowWindow());
            sendControl(state, opened);
        } catch (TerminalOperationException e) {
            sendError(state, e.code(), e.getMessage());
            cleanupAndClose(state, CloseStatus.NORMAL);
        } catch (RuntimeException e) {
            log.warn("终端 open 握手异常: error={}", e.getMessage());
            sendError(state, TerminalErrorCode.INTERNAL_ERROR, "启动终端会话失败");
            cleanupAndClose(state, CloseStatus.SERVER_ERROR);
        }
    }

    private void handleResize(ConnectionState state, JsonNode root) {
        TerminalSessionService.TerminalSessionHandle handle = state.handle;
        if (handle == null) {
            return;
        }
        int cols = root.path("cols").asInt(0);
        int rows = root.path("rows").asInt(0);
        if (cols > 0 && rows > 0) {
            handle.resize(cols, rows);
        }
    }

    private void handleAck(ConnectionState state, JsonNode root) {
        TerminalSessionService.TerminalSessionHandle handle = state.handle;
        if (handle == null) {
            return;
        }
        int bytes = root.path("bytes").asInt(0);
        if (bytes > 0) {
            handle.ack(bytes);
        }
    }

    void sendHeartbeats() {
        long now = System.currentTimeMillis();
        Map<String, Object> ping = Map.of("type", "ping", "ts", now);
        for (ConnectionState state : connections.values()) {
            if (!sendControl(state, ping)) {
                cleanupAndClose(state, CloseStatus.GOING_AWAY);
            }
        }
    }

    private void sendError(ConnectionState state, TerminalErrorCode code, String message) {
        sendControl(state, Map.of(
                "type", "error",
                "code", code.name(),
                "message", message == null ? "" : message
        ));
    }

    private boolean sendControl(ConnectionState state, Map<String, Object> payload) {
        if (state.cleaned.get() || !state.bufferedSession.isOpen()) {
            return false;
        }
        try {
            String json = objectMapper.writeValueAsString(payload);
            state.bufferedSession.sendMessage(new TextMessage(json));
            return true;
        } catch (Exception e) {
            log.debug("发送终端控制帧失败: session={}, error={}", state.rawSession.getId(), e.getMessage());
            return false;
        }
    }

    private void cleanupAndClose(ConnectionState state, CloseStatus status) {
        cleanup(state.rawSession.getId(), true);
        closeSessionQuietly(state.rawSession, status);
    }

    private void cleanup(String wsSessionId, boolean unregisterDevice) {
        ConnectionState state = connections.remove(wsSessionId);
        if (state == null || !state.cleaned.compareAndSet(false, true)) {
            return;
        }
        state.cancelOpenTimeout();
        if (unregisterDevice) {
            deviceRegistry.unregister(state.rawSession);
        }
        TerminalSessionService.TerminalSessionHandle handle = state.handle;
        state.handle = null;
        if (handle != null) {
            handle.close();
        }
    }

    private static String deviceIdOf(WebSocketSession session) {
        Object value = session.getAttributes().get(RemoteCredentialResolver.DEVICE_ID_ATTRIBUTE);
        return value instanceof String deviceId && !deviceId.isBlank() ? deviceId : null;
    }

    private static void closeSessionQuietly(WebSocketSession session, CloseStatus status) {
        try {
            if (session.isOpen()) {
                session.close(status);
            }
        } catch (Exception ignored) {
            // 断开中连接无需再次报错。
        }
    }

    @PreDestroy
    public void destroy() {
        for (ConnectionState state : connections.values()) {
            cleanupAndClose(state, CloseStatus.GOING_AWAY);
        }
        scheduler.shutdownNow();
    }

    private final class SessionOutputBridge implements TerminalSessionService.TerminalSessionListener {
        private final ConnectionState state;

        private SessionOutputBridge(ConnectionState state) {
            this.state = state;
        }

        @Override
        public void onOutput(byte[] chunk) {
            if (state.cleaned.get() || !state.bufferedSession.isOpen()) {
                cleanup(state.rawSession.getId(), true);
                return;
            }
            try {
                state.bufferedSession.sendMessage(new BinaryMessage(chunk));
            } catch (Exception e) {
                log.debug("发送终端输出帧失败: session={}, error={}", state.rawSession.getId(), e.getMessage());
                cleanupAndClose(state, CloseStatus.GOING_AWAY);
            }
        }

        @Override
        public void onExit(TerminalExitInfo exitInfo) {
            Map<String, Object> frame = new LinkedHashMap<>();
            frame.put("type", "exit");
            frame.put("exitCode", exitInfo.exitCode());
            frame.put("signal", exitInfo.signal());
            sendControl(state, frame);
            cleanupAndClose(state, CloseStatus.NORMAL);
        }
    }

    private static final class ConnectionState {
        private final WebSocketSession rawSession;
        private final WebSocketSession bufferedSession;
        private final AtomicBoolean cleaned = new AtomicBoolean(false);
        private volatile TerminalSessionService.TerminalSessionHandle handle;
        private volatile ScheduledFuture<?> openTimeout;
        private volatile long lastPongAt = System.currentTimeMillis();

        private ConnectionState(WebSocketSession rawSession, WebSocketSession bufferedSession) {
            this.rawSession = rawSession;
            this.bufferedSession = bufferedSession;
        }

        private void cancelOpenTimeout() {
            ScheduledFuture<?> future = this.openTimeout;
            this.openTimeout = null;
            if (future != null) {
                future.cancel(false);
            }
        }
    }
}
