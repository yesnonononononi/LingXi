package com.summit.dp.remote.infrastructure.security;

import com.summit.dp.remote.application.RemoteToken;
import com.summit.dp.remote.application.RemoteTokenService;
import com.summit.dp.remote.domain.repo.RemoteDeviceRepository;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Set;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import lombok.extern.slf4j.Slf4j;

/**
 * 统一接入鉴权：除匿名端点外，所有请求都必须携带有效 Bearer token。
 *
 * <p><b>为什么按来源地址开豁免是错的</b>：本机 CORS 全开，任何网页里的 JS 都能向 127.0.0.1
 * 发请求并读到响应。只要给回环地址免鉴权，网页就等于拿到了 agent 的完整控制权。
 * 因此回环与局域网走同一套校验，桌面端作为「已登记设备」拿自己的 token。</p>
 *
 * <p><b>有效性判据是两段</b>：① 签名与有效期由 {@link RemoteTokenService} 校验；
 * ② 设备是否仍被允许，查台账 {@code remote_device}。撤销设备只删行，不需要换密钥或维护黑名单。</p>
 *
 * <p>异步请求（SSE）只在此处校验一次：{@code OncePerRequestFilter} 的 async/error 派发默认不再过滤，
 * 而事件流的前提正是首个请求已通过鉴权。</p>
 *
 * <p><b>插拔</b>：{@code lingxi.remote.enabled=false} 时本过滤器整个不装配（连同凭证发布），
 * 等价于移除接入层，而不是「装了但放行」。</p>
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "lingxi.remote", name = "enabled", havingValue = "true", matchIfMissing = true)
public class RemoteAuthFilter extends OncePerRequestFilter {

    private static final String AUTHORIZATION = "Authorization";
    private static final String BEARER_PREFIX = "Bearer ";

    /** 全链路唯一的匿名端点：手机还没有 token，只能靠一次性配对码换。 */
    private static final Set<String> ANONYMOUS_PATHS = Set.of("/remote/pairing/exchange");

    /** 媒体资源无法带请求头，只对 GET 放行的查询参数名。 */
    private static final String ACCESS_TOKEN_PARAM = "access_token";

    private static final String UNAUTHORIZED_BODY = "{\"code\":401,\"errMsg\":\"设备未授权，请重新配对\"}";

    private final RemoteTokenService tokenService;
    private final RemoteDeviceRepository repository;

    public RemoteAuthFilter(RemoteTokenService tokenService, RemoteDeviceRepository repository) {
        this.tokenService = tokenService;
        this.repository = repository;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        // CORS 预检不带凭证，必须放行，否则浏览器连真正的请求都发不出去。
        if ("OPTIONS".equalsIgnoreCase(request.getMethod()) || isAnonymous(request)) {
            chain.doFilter(request, response);
            return;
        }

        RemoteToken token = resolve(request);
        if (token == null || repository.findById(token.deviceId()).isEmpty()) {
            reject(response);
            return;
        }
        chain.doFilter(request, response);
    }

    private boolean isAnonymous(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String contextPath = request.getContextPath();
        String path = contextPath.isEmpty() ? uri : uri.substring(contextPath.length());
        return ANONYMOUS_PATHS.contains(path);
    }

    /**
     * 取请求携带的凭证。
     *
     * <p>优先读 {@code Authorization} 头；GET 请求额外接受 {@code access_token} 查询参数 ——
     * {@code <img src>} 与下载链接无法自定义请求头，这是浏览器语义下唯一的传递方式。</p>
     *
     * <p>代价是凭证会出现在访问日志与 Referer 里，因此这个参数<b>只对 GET 生效</b>：
     * 写操作一律不是 GET，即使凭证落到攻击者手里，也无法用 {@code <img src>} 这种
     * 不带请求头、不读响应的方式触发副作用。放开本参数前必须先确认目标端点只读。</p>
     */
    private RemoteToken resolve(HttpServletRequest request) {
        String raw = bearerToken(request);
        if (raw == null && "GET".equalsIgnoreCase(request.getMethod())) {
            raw = request.getParameter(ACCESS_TOKEN_PARAM);
        }
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return tokenService.resolve(raw.trim());
        } catch (RuntimeException e) {
            // 签名不符 / 过期 / 结构非法都归到「无效凭证」，不向调用方泄露是哪一种。
            log.debug("远程接入 token 校验失败: {}", e.getMessage());
            return null;
        }
    }

    private String bearerToken(HttpServletRequest request) {
        String header = request.getHeader(AUTHORIZATION);
        if (header == null || !header.startsWith(BEARER_PREFIX)) {
            return null;
        }
        return header.substring(BEARER_PREFIX.length());
    }

    private void reject(HttpServletResponse response) throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType("application/json");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(UNAUTHORIZED_BODY);
    }
}
