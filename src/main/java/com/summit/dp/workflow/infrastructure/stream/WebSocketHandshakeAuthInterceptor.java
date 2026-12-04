package com.summit.dp.workflow.infrastructure.stream;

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
 * WebSocket 握手鉴权：与 REST 侧共用同一套令牌判据。
 *
 * <p><b>为什么必须在握手阶段拦</b>：{@code RemoteAuthFilter} 是 Servlet 过滤器，
 * 而 WS 握手虽也是 GET，却在连接升级后脱离过滤器链 —— 只在过滤器里校验，
 * 等于连接建好后可以无限期接收推送而没有身份。</p>
 *
 * <p><b>判据不在这里，也不另立一套</b>：提取凭证、验签、回查设备台账统一由
 * {@link RemoteCredentialResolver} 完成，与 REST 过滤器是同一份实现。本类只负责
 * 「把请求的凭证来源喂给它」和「握手期固定根会话」。多写一份判据意味着未来加规则必定漏一边，
 * 而漏掉的通常就是这种不容易察觉的通道。</p>
 */
@Slf4j
@Component
public class WebSocketHandshakeAuthInterceptor implements HandshakeInterceptor {

    /** 握手期写入的根会话键；处理器据此登记连接。 */
    static final String ROOT_SESSION_ATTRIBUTE = "rootSessionId";

    private static final String AUTHORIZATION = "Authorization";
    private static final String ROOT_SESSION_PARAM = "rootSessionId";

    private final RemoteCredentialResolver credentials;

    public WebSocketHandshakeAuthInterceptor(RemoteCredentialResolver credentials) {
        this.credentials = credentials;
    }

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                   WebSocketHandler wsHandler, Map<String, Object> attributes) {
        String query = request.getURI().getQuery();
        // WS 客户端常无法自定义请求头，因此与 GET 媒体请求同口径允许 access_token 查询参数。
        RemoteToken token = credentials.resolve(request.getHeaders().getFirst(AUTHORIZATION),
                RemoteCredentialResolver.queryParam(query, RemoteCredentialResolver.ACCESS_TOKEN_PARAM));
        if (token == null) {
            // 不向调用方区分「签名错」「过期」「设备已撤销」，避免成为探测接口。
            log.debug("WS 握手鉴权失败: path={}", request.getURI().getPath());
            return false;
        }
        attributes.put(ROOT_SESSION_ATTRIBUTE, rootSessionIdOf(query));
        log.debug("WS 握手通过: device={}, rootSessionId={}",
                token.deviceId(), attributes.get(ROOT_SESSION_ATTRIBUTE));
        return true;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                               WebSocketHandler wsHandler, Exception exception) {
        // 无需收尾：连接登记发生在处理器 afterConnectionEstablished。
    }

    /**
     * 从查询串取根会话 ID。
     *
     * <p>与 REST 侧的订阅端点同口径：由手机端显式给出，处理器不再二次解析。
     * 非法或缺失时返回 {@code 0}，处理器据此拒绝登记（0 是「自身即根」的哨兵，不是合法主键）。</p>
     */
    private long rootSessionIdOf(String query) {
        String raw = RemoteCredentialResolver.queryParam(query, ROOT_SESSION_PARAM);
        if (raw == null) {
            return 0L;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            return 0L;
        }
    }
}
