package com.summit.dp.devicecontrol;

import com.summit.dp.remote.application.RemoteCredentialResolver;
import com.summit.dp.remote.application.RemoteToken;

import lombok.extern.slf4j.Slf4j;

import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

import java.util.Map;

/**
 * 手机设备控机 WebSocket 握手鉴权拦截器。
 *
 * <p>复用 {@link RemoteCredentialResolver} 与 REST/聊天 WS 保持完全一致的身份校验与台账回查，
 * 校验通过后将 {@code deviceId} 与 {@code deviceName} 固定到会话属性。</p>
 */
@Slf4j
@Component
public class DeviceWebSocketHandshakeInterceptor implements HandshakeInterceptor {

    /** 握手属性键：设备标识。 */
    static final String DEVICE_ID_ATTR = "deviceId";

    /** 握手属性键：设备展示名。 */
    static final String DEVICE_NAME_ATTR = "deviceName";

    private static final String AUTHORIZATION = "Authorization";

    private final RemoteCredentialResolver credentials;

    public DeviceWebSocketHandshakeInterceptor(RemoteCredentialResolver credentials) {
        this.credentials = credentials;
    }

    @Override
    public boolean beforeHandshake(ServerHttpRequest request,
                                   ServerHttpResponse response,
                                   WebSocketHandler wsHandler,
                                   Map<String, Object> attributes) {
        String query = request.getURI().getQuery();
        RemoteToken token = credentials.resolve(
                request.getHeaders().getFirst(AUTHORIZATION),
                RemoteCredentialResolver.queryParam(query, RemoteCredentialResolver.ACCESS_TOKEN_PARAM));
        if (token == null || token.deviceId() == null || token.deviceId().isBlank()) {
            log.debug("设备控机 WS 握手鉴权失败: path={}", request.getURI().getPath());
            return false;
        }
        attributes.put(DEVICE_ID_ATTR, token.deviceId());
        attributes.put(DEVICE_NAME_ATTR, token.name() == null ? "" : token.name());
        log.debug("设备控机 WS 握手通过: deviceId={}, name={}", token.deviceId(), token.name());
        return true;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request,
                               ServerHttpResponse response,
                               WebSocketHandler wsHandler,
                               Exception exception) {
        // 登记逻辑在连接建立后由 DeviceWebSocketHandler 触发。
    }
}
