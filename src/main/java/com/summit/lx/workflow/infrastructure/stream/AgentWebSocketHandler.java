package com.summit.lx.workflow.infrastructure.stream;

import com.summit.lx.remote.application.RemoteCredentialResolver;
import lombok.extern.slf4j.Slf4j;

import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

/**
 * WS 连接生命周期处理器：登记 / 摘流 / 客户端帧处理。
 *
 * <p>只做三件事，不含任何事件语义 —— 推送内容是 {@link WebSocketEventTransport} 的职责，
 * 鉴权由统一的 {@code RemoteWebSocketAuthInterceptor} 完成。</p>
 *
 * <p><b>客户端上行目前只有心跳回执</b>：手机端收到 {@code HEARTBEAT} 后回一帧，
 * 用于服务端确认「这条连接真的活着」而非仅「写得出去」。不做业务上行：
 * 所有写操作仍走既有 REST 接口，WS 是单向推送通道，避免出现两套写入口。</p>
 */
@Slf4j
@Component
public class AgentWebSocketHandler extends TextWebSocketHandler {

    private static final String ROOT_SESSION_PARAM = "rootSessionId";

    private final WebSocketEventTransport transport;

    public AgentWebSocketHandler(WebSocketEventTransport transport) {
        this.transport = transport;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        long rootSessionId = rootSessionIdOf(session);
        if (rootSessionId <= 0) {
            // 握手期已校验凭证，这里只剩「路由键不合法」一种原因：直接关，不留半挂连接。
            log.debug("WS 连接缺少合法 rootSessionId，拒绝登记: session={}", session.getId());
            closeQuietly(session);
            return;
        }
        if (!transport.attach(rootSessionId, session)) {
            closeQuietly(session);
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        // 上行仅用于保活：内容不参与业务，读取即可证明连接可用。
        log.debug("WS 上行帧: session={}, payload={}", session.getId(), message.getPayload());
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        long rootSessionId = rootSessionIdOf(session);
        if (rootSessionId > 0) {
            transport.detach(rootSessionId, session);
        }
        log.debug("WS 连接关闭: session={}, status={}", session.getId(), status);
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        log.debug("WS 传输错误: session={}, error={}", session.getId(), exception.getMessage());
        closeQuietly(session);
    }

    /** 从查询串解析根会话路由键；缺失或非正数返回 0。 */
    private long rootSessionIdOf(WebSocketSession session) {
        if (session.getUri() == null) {
            return 0L;
        }
        String raw = RemoteCredentialResolver.queryParam(session.getUri().getQuery(), ROOT_SESSION_PARAM);
        if (raw == null) {
            return 0L;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    private void closeQuietly(WebSocketSession session) {
        try {
            session.close();
        } catch (Exception e) {
            log.debug("关闭 WS 会话失败: {}", e.getMessage());
        }
    }
}
