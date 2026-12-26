package com.summit.lx.remote.infrastructure.security;

import com.summit.lx.remote.application.RemoteCredentialResolver;
import com.summit.lx.remote.application.RemoteToken;
import com.summit.lx.remote.application.WsTicketService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Set;

/**
 * 统一接入鉴权：除匿名端点外，所有请求都必须携带有效凭证。
 *
 * <p><b>为什么按来源地址开豁免是错的</b>：本机 CORS 全开，任何网页里的 JS 都能向 127.0.0.1
 * 发请求并读到响应。只要给回环地址免鉴权，网页就等于拿到了 agent 的完整控制权。
 * 因此回环与局域网、本机与远端走同一套校验，没有例外身份。</p>
 *
 * <p><b>匿名端点只有「还没有凭证的人才需要的那几个」</b>：取后端身份、用接入码接入、
 * 领挑战串、用签名换 token。它们本身构成不了访问，接入码是一次性的、挑战串也是。
 * 另加 {@code /startup/ready}：启动器在拿到凭证之前就要轮询它，它只返回一个状态码。</p>
 *
 * <p><b>判据本身不在这里</b>：提取凭证、验签、回查设备台账都由 {@link RemoteCredentialResolver}
 * 完成（WS 握手走同一份实现）。本过滤器只负责「哪些路径可以匿名」和「拒绝时怎么响应」。</p>
 *
 * <p>异步请求（SSE）只在此处校验一次：{@code OncePerRequestFilter} 的 async/error 派发默认不再过滤，
 * 而事件流的前提正是首个请求已通过鉴权。</p>
 *
 * <p><b>插拔</b>：{@code lingxi.remote.enabled=false} 时本过滤器整个不装配（连同接入码发布），
 * 等价于移除接入层，而不是「装了但放行」。</p>
 */
@Slf4j
public class RemoteAuthFilter extends OncePerRequestFilter {

    /**
     * 排在 CORS 之后、其余业务过滤器之前。
     *
     * <p>必须晚于 CORS：拒绝时本过滤器直接写 401 并结束链路，CORS 若排在后面，
     * 那个 401 就不带跨域头，浏览器不会把状态码暴露给页面，客户端只能看到"连不上"，
     * 401 自愈与重新接入提示全部失效。顺序写在这里而不是依赖默认值，是为了让这条约束在代码里可见。</p>
     */
    public static final int FILTER_ORDER = Ordered.HIGHEST_PRECEDENCE + 10;

    /**
     * 全链路唯一的匿名路径集合：建立凭证的入口、就绪探针，以及由本机回环 + 会话级随机令牌独立鉴权的外部协作回调 MCP 端点。
     * 注意：{@code /internal/acp-collab-mcp} 须与 {@code ExternalTeamMcpRegistry.ENDPOINT_PATH} 保持同源一致（remote 模块不反向依赖 workflow）。
     */
    private static final Set<String> ANONYMOUS_PATHS = Set.of(
            "/startup/ready",
            "/remote/identity",
            "/remote/bootstrap",
            "/remote/auth/challenge",
            "/remote/auth/token",
            "/internal/acp-collab-mcp");

    private static final String UNAUTHORIZED_BODY = "{\"code\":401,\"errMsg\":\"设备未授权，请重新接入\"}";

    private final RemoteCredentialResolver credentials;

    public RemoteAuthFilter(RemoteCredentialResolver credentials) {
        this.credentials = credentials;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        // CORS 预检不带凭证，必须放行，否则浏览器连真正的请求都发不出去。
        if ("OPTIONS".equalsIgnoreCase(request.getMethod()) || isAnonymous(request)) {
            chain.doFilter(request, response);
            return;
        }

        RemoteToken token = resolveRequestToken(request);
        if (token == null) {
            reject(response);
            return;
        }
        // 控制器据此判断「这次请求是谁发的」，用于拒绝撤销当前设备这类自伤操作。
        request.setAttribute(RemoteCredentialResolver.DEVICE_ID_ATTRIBUTE, token.deviceId());
        chain.doFilter(request, response);
    }

    /**
     * 按请求类型选择凭证解析路径：WebSocket 升级请求允许一次性 {@code ws_ticket}，
     * 校验成功后通过请求属性传递给握手拦截器，避免同一票据被二次消费。
     */
    private RemoteToken resolveRequestToken(HttpServletRequest request) {
        String authHeader = request.getHeader(RemoteCredentialResolver.AUTHORIZATION_HEADER);
        String queryToken = queryToken(request);
        if (isWebSocketUpgrade(request)) {
            String wsTicket = RemoteCredentialResolver.queryParam(request.getQueryString(),
                    RemoteCredentialResolver.WS_TICKET_PARAM);
            if (wsTicket != null) {
                String scope = WsTicketService.scopeForPath(requestPath(request));
                return credentials.resolveWsUpgrade(authHeader, queryToken, wsTicket, scope);
            }
        }
        return credentials.resolve(authHeader, queryToken);
    }

    private boolean isWebSocketUpgrade(HttpServletRequest request) {
        return "GET".equalsIgnoreCase(request.getMethod())
                && "websocket".equalsIgnoreCase(request.getHeader("Upgrade"));
    }

    private String requestPath(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String contextPath = request.getContextPath();
        return contextPath.isEmpty() ? uri : uri.substring(contextPath.length());
    }

    private boolean isAnonymous(HttpServletRequest request) {
        return ANONYMOUS_PATHS.contains(requestPath(request));
    }

    /**
     * 查询参数里的凭证，只对 GET 开放。
     *
     * <p>代价是凭证会出现在访问日志与 Referer 里，因此这个参数<b>只对 GET 生效</b>：
     * 写操作一律不是 GET，即使凭证落到攻击者手里，也无法用 {@code <img src>} 这种
     * 不带请求头、不读响应的方式触发副作用。放开本参数前必须先确认目标端点只读。</p>
     */
    private String queryToken(HttpServletRequest request) {
        if (!"GET".equalsIgnoreCase(request.getMethod())) {
            return null;
        }
        return RemoteCredentialResolver.queryParam(request.getQueryString(),
                RemoteCredentialResolver.ACCESS_TOKEN_PARAM);
    }

    private void reject(HttpServletResponse response) throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType("application/json");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(UNAUTHORIZED_BODY);
    }
}
