package com.summit.lx.shared.ws;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

import java.util.List;

/**
 * 全站 WebSocket 统一基础设施配置。
 *
 * <p>集中启用 WebSocket 并汇总全部 {@link WebSocketEndpointRegistrar} 完成注册。</p>
 */
@Slf4j
@Configuration
@EnableWebSocket
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class WebSocketInfrastructureConfig implements WebSocketConfigurer {

    private final List<WebSocketEndpointRegistrar> registrars;
    private final RemoteWebSocketAuthInterceptor authInterceptor;

    public WebSocketInfrastructureConfig(List<WebSocketEndpointRegistrar> registrars,
                                         RemoteWebSocketAuthInterceptor authInterceptor) {
        this.registrars = registrars;
        this.authInterceptor = authInterceptor;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        for (WebSocketEndpointRegistrar registrar : registrars) {
            registrar.register(registry, authInterceptor);
        }
        log.info("已完成 {} 个 WebSocket 端点注册器装配", registrars.size());
    }
}
