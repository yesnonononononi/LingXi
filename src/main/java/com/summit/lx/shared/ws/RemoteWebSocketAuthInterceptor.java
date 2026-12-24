package com.summit.lx.shared.ws;

import com.summit.lx.remote.application.RemoteAccessProperties;
import com.summit.lx.remote.application.RemoteCredentialResolver;
import com.summit.lx.remote.application.RemoteToken;
import com.summit.lx.remote.application.WsTicketService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

import java.util.Map;

/**
 * 通用 WebSocket 握手鉴权拦截器。
 *
 * <p>只负责将已通过接入层鉴权的设备身份写入 {@code WebSocketSession} 属性，不耦合任何业务路由参数。</p>
 *
 * <p>升级请求会先经过 {@code RemoteAuthFilter}：若过滤器已经完成鉴权（尤其是消费了一次性 {@code ws_ticket}）
 * 并写入 {@link RemoteCredentialResolver#DEVICE_ID_ATTRIBUTE}，本拦截器直接承接该属性，避免重复消费票据；
 * 若绕过过滤器（如测试环境或非 Servlet 场景），则回退调用 {@link RemoteCredentialResolver#resolveWsUpgrade}。</p>
 */
@Slf4j
@Component
public class RemoteWebSocketAuthInterceptor implements HandshakeInterceptor {

    private static final String AUTHORIZATION = "Authorization";

    private final RemoteCredentialResolver credentials;
    private final RemoteAccessProperties properties;

    public RemoteWebSocketAuthInterceptor(RemoteCredentialResolver credentials,
                                          RemoteAccessProperties properties) {
        this.credentials = credentials;
        this.properties = properties;
    }

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                   WebSocketHandler wsHandler, Map<String, Object> attributes) {
        if (!properties.enabled()) {
            return true;
        }
        String verifiedDeviceId = authenticatedDeviceFromServlet(request);
        if (verifiedDeviceId != null) {
            attributes.put(RemoteCredentialResolver.DEVICE_ID_ATTRIBUTE, verifiedDeviceId);
            log.debug("WS 握手承接过滤器鉴权身份: device={}, path={}",
                    verifiedDeviceId, request.getURI().getPath());
            return true;
        }
        String query = request.getURI().getQuery();
        String scope = WsTicketService.scopeForPath(requestPath(request));
        RemoteToken token = credentials.resolveWsUpgrade(
                request.getHeaders().getFirst(AUTHORIZATION),
                RemoteCredentialResolver.queryParam(query, RemoteCredentialResolver.ACCESS_TOKEN_PARAM),
                RemoteCredentialResolver.queryParam(query, RemoteCredentialResolver.WS_TICKET_PARAM),
                scope);
        if (token == null) {
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            log.debug("WS 握手鉴权失败: path={}", request.getURI().getPath());
            return false;
        }
        attributes.put(RemoteCredentialResolver.DEVICE_ID_ATTRIBUTE, token.deviceId());
        log.debug("WS 握手通过: device={}, path={}", token.deviceId(), request.getURI().getPath());
        return true;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                               WebSocketHandler wsHandler, Exception exception) {
        // 连接登记由各业务处理器自身完成。
    }

    /** 若 Servlet 过滤器已完成鉴权，直接读取请求属性以避免一次性票据被二次消费。 */
    private String authenticatedDeviceFromServlet(ServerHttpRequest request) {
        if (!(request instanceof ServletServerHttpRequest servlet)) {
            return null;
        }
        Object raw = servlet.getServletRequest().getAttribute(RemoteCredentialResolver.DEVICE_ID_ATTRIBUTE);
        return raw instanceof String deviceId && !deviceId.isBlank() ? deviceId : null;
    }

    private String requestPath(ServerHttpRequest request) {
        String path = request.getURI().getPath();
        if (request instanceof ServletServerHttpRequest servlet) {
            String contextPath = servlet.getServletRequest().getContextPath();
            if (contextPath != null && !contextPath.isEmpty() && path.startsWith(contextPath)) {
                return path.substring(contextPath.length());
            }
        }
        return path;
    }
}
