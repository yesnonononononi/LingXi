package com.summit.lx.terminal.api;

import com.summit.lx.shared.ws.WebSocketEndpointRegistrar;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.HandshakeInterceptor;

/**
 * 交互式终端 WebSocket 端点注册。
 */
@Slf4j
@Component
public class TerminalWebSocketRegistrar implements WebSocketEndpointRegistrar {

    /** 终端 WebSocket 端点路径。 */
    public static final String ENDPOINT = "/ws/terminal";

    private static final String[] ALLOWED_ORIGINS = {"*"};

    private final TerminalWebSocketHandler handler;

    public TerminalWebSocketRegistrar(TerminalWebSocketHandler handler) {
        this.handler = handler;
    }

    @Override
    public void register(WebSocketHandlerRegistry registry, HandshakeInterceptor authInterceptor) {
        registry.addHandler(handler, ENDPOINT)
                .addInterceptors(authInterceptor)
                .setAllowedOriginPatterns(ALLOWED_ORIGINS);
        log.info("注册 WS 端点: {}", ENDPOINT);
    }
}
