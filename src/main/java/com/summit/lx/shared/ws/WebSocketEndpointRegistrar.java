package com.summit.lx.shared.ws;

import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.HandshakeInterceptor;

/**
 * WebSocket 端点注册扩展点。
 *
 * <p>各业务模块实现此接口即可将自身端点挂入全站统一的 WebSocket 基础设施与鉴权拦截器，
 * 避免分散声明 {@code @EnableWebSocket}。</p>
 */
public interface WebSocketEndpointRegistrar {

    /**
     * 注册端点处理器并挂载统一的握手鉴权拦截器。
     *
     * @param registry        Spring WebSocket 处理器注册表
     * @param authInterceptor 统一的远程接入握手鉴权拦截器
     */
    void register(WebSocketHandlerRegistry registry, HandshakeInterceptor authInterceptor);
}
