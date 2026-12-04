package com.summit.dp.devicecontrol;

import lombok.extern.slf4j.Slf4j;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

/**
 * 设备级控机 WebSocket 端点配置。
 *
 * <p>独立于会话推送通道 {@code /a/ws/agent}，以设备 ID 为键维护双向 RPC 长连。</p>
 */
@Slf4j
@Configuration
@EnableWebSocket
public class DeviceWebSocketConfig implements WebSocketConfigurer {

    /** 手机设备控机 WS 端点路径。 */
    public static final String ENDPOINT = "/a/ws/device";

    private static final String[] ALLOWED_ORIGINS = {"*"};

    private final DeviceWebSocketHandler handler;
    private final DeviceWebSocketHandshakeInterceptor authInterceptor;

    public DeviceWebSocketConfig(DeviceWebSocketHandler handler,
                                 DeviceWebSocketHandshakeInterceptor authInterceptor) {
        this.handler = handler;
        this.authInterceptor = authInterceptor;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(handler, ENDPOINT)
                .addInterceptors(authInterceptor)
                .setAllowedOriginPatterns(ALLOWED_ORIGINS);
        log.info("注册设备控机 WS 端点: {}", ENDPOINT);
    }
}
