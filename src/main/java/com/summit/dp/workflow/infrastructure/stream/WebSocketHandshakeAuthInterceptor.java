package com.summit.dp.workflow.infrastructure.stream;

import com.summit.dp.remote.application.RemoteToken;
import com.summit.dp.remote.application.RemoteTokenService;
import com.summit.dp.remote.domain.repo.RemoteDeviceRepository;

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
 * <p><b>判据与 {@code RemoteAuthFilter} 完全一致，不另立一套</b>：
 * ① 签名与有效期由 {@link RemoteTokenService} 校验；
 * ② 设备是否仍被允许，查台账 {@code remote_device}。撤销设备只删行，不需要黑名单。
 * 凭证来源也保持兼容：优先 {@code Authorization} 头，
 * 其次 {@code access_token} 查询参数（浏览器与 App 的 WS 客户端无法稳定自定义请求头）。</p>
 *
 * <p><b>会话标识在握手期就固定下来</b>：解析出的根会话写入 attributes，
 * 处理器只读不算，避免推送时再查一次执行表。</p>
 */
@Slf4j
@Component
public class WebSocketHandshakeAuthInterceptor implements HandshakeInterceptor {

    /** 握手期写入的根会话键；处理器据此登记连接。 */
    static final String ROOT_SESSION_ATTRIBUTE = "rootSessionId";

    private static final String AUTHORIZATION = "Authorization";
    private static final String BEARER_PREFIX = "Bearer ";
    private static final String ACCESS_TOKEN_PARAM = "access_token";

    private final RemoteTokenService tokenService;
    private final RemoteDeviceRepository repository;

    public WebSocketHandshakeAuthInterceptor(RemoteTokenService tokenService,
                                             RemoteDeviceRepository repository) {
        this.tokenService = tokenService;
        this.repository = repository;
    }

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                   WebSocketHandler wsHandler, Map<String, Object> attributes) {
        RemoteToken token = resolveToken(request);
        if (token == null || repository.findById(token.deviceId()).isEmpty()) {
            // 不向调用方区分「签名错」「过期」「设备已撤销」，避免成为探测接口。
            log.debug("WS 握手鉴权失败: path={}", request.getURI().getPath());
            return false;
        }
        attributes.put(ROOT_SESSION_ATTRIBUTE, rootSessionIdOf(request));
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
    private long rootSessionIdOf(ServerHttpRequest request) {
        String raw = request.getURI().getQuery();
        if (raw == null || raw.isBlank()) {
            return 0L;
        }
        for (String pair : raw.split("&")) {
            int eq = pair.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            if (!"rootSessionId".equals(pair.substring(0, eq))) {
                continue;
            }
            try {
                return Long.parseLong(pair.substring(eq + 1).trim());
            } catch (NumberFormatException e) {
                return 0L;
            }
        }
        return 0L;
    }

    /** 取凭证：优先请求头，其次查询参数（WS 客户端常无法自定义头）。 */
    private RemoteToken resolveToken(ServerHttpRequest request) {
        String raw = bearerToken(request);
        if (raw == null) {
            raw = queryToken(request);
        }
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return tokenService.resolve(raw.trim());
        } catch (RuntimeException e) {
            log.debug("WS 握手 token 校验失败: {}", e.getMessage());
            return null;
        }
    }

    private String bearerToken(ServerHttpRequest request) {
        String header = request.getHeaders().getFirst(AUTHORIZATION);
        if (header == null || !header.startsWith(BEARER_PREFIX)) {
            return null;
        }
        return header.substring(BEARER_PREFIX.length());
    }

    private String queryToken(ServerHttpRequest request) {
        String raw = request.getURI().getQuery();
        if (raw == null || raw.isBlank()) {
            return null;
        }
        for (String pair : raw.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && ACCESS_TOKEN_PARAM.equals(pair.substring(0, eq))) {
                return pair.substring(eq + 1);
            }
        }
        return null;
    }
}
