package com.summit.lx.shared.ws;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean;

import java.util.List;

/**
 * 全站 WebSocket 统一基础设施配置。
 *
 * <p>集中启用 WebSocket 并汇总全部 {@link WebSocketEndpointRegistrar} 完成注册，
 * 同时统一约束文本与二进制帧缓冲上限。</p>
 */
@Slf4j
@Configuration
@EnableWebSocket
public class WebSocketInfrastructureConfig implements WebSocketConfigurer {

    /** 单条文本控制帧缓冲上限（128KB）。 */
    static final int MAX_TEXT_MESSAGE_BUFFER_SIZE = 128 * 1024;
    /** 单条二进制数据帧缓冲上限（256KB）。 */
    static final int MAX_BINARY_MESSAGE_BUFFER_SIZE = 256 * 1024;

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

    /** 统一配置 Servlet WebSocket 容器的文本与二进制消息缓冲上限。 */
    @Bean
    public ServletServerContainerFactoryBean createWebSocketContainer() {
        ServletServerContainerFactoryBean container = new ServletServerContainerFactoryBean();
        container.setMaxTextMessageBufferSize(MAX_TEXT_MESSAGE_BUFFER_SIZE);
        container.setMaxBinaryMessageBufferSize(MAX_BINARY_MESSAGE_BUFFER_SIZE);
        return container;
    }
}
