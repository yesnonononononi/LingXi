package com.summit.lx.workflow.infrastructure.stream;

import com.summit.lx.shared.ws.WebSocketEndpointRegistrar;
import lombok.extern.slf4j.Slf4j;

import org.springframework.stereotype.Component;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.HandshakeInterceptor;

/**
 * Agent 事件流 WS 端点注册：挂入全站统一的 WebSocket 基础设施。
 *
 * <p><b>为什么不再开端口</b>：手机端已经配对并持有 {@code baseUrl}，多一个端口就多一套
 * 防火墙与地址发现逻辑；同端口复用现有连通的链路。</p>
 *
 * <p><b>路径采用 {@code /a/ws/agent}</b>：与聊天接口 {@code /a/completion/**} 同一前缀，
 * 便于前端按同一份 baseUrl 拼接，也便于反向代理统一按 {@code /a/} 转发。</p>
 *
 * <p><b>不用 SockJS</b>：SockJS 的降级传输依赖 {@code XMLHttpRequest}，而手机端 App 运行时
 * 没有该对象（与 SSE 无法消费是同一根因）。原生 WS 握手失败时由前端的轮询兜底接管，
 * 不引入一个在目标端必然不可用的兼容层。</p>
 */
@Slf4j
@Component
public class AgentWebSocketConfig implements WebSocketEndpointRegistrar {

    /** WS 端点路径，手机端按 {@code ws(s)://host:port/a/ws/agent} 连接。 */
    public static final String ENDPOINT = "/a/ws/agent";

    /** 握手允许的来源：与 CORS 口径一致，本机与局域网直连都需要。 */
    private static final String[] ALLOWED_ORIGINS = {"*"};

    private final AgentWebSocketHandler handler;

    public AgentWebSocketConfig(AgentWebSocketHandler handler) {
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
