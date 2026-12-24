package com.summit.lx.remote.application;

import com.summit.lx.remote.domain.model.RemoteDevice;
import com.summit.lx.remote.domain.repo.RemoteDeviceRepository;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.Map;

/**
 * 远程接入凭证的唯一提取与判定入口。
 *
 * <p><b>为什么必须只有一处</b>：REST 过滤器与 WebSocket 握手拦截器面对的是同一台后端、
 * 同一批 token、同一份设备台账。判据一旦各写一份，加一条规则（例如作用域、租户、设备类型限制）
 * 就必然漏掉一边 —— 而漏掉的那一边通常是 WS 这种不容易察觉的通道。因此这里统一承担三件事：
 * ① 从请求里取原始凭证；② 用签名与有效期判定它是否可信；③ 回查设备台账判断是否仍然有权访问。</p>
 *
 * <p><b>两种调用方只差「凭证可以从哪里来」</b>：Servlet 过滤器的 GET 请求可从
 * {@code access_token} 查询参数取（媒体地址无法自定义请求头）；WS 握手是 GET，
 * 但浏览器与 App 的 WS 客户端同样无法稳定自定义请求头，也允许查询参数。这个差异由调用方
 * 声明，<b>不改变其余判据</b>。</p>
 *
 * <p>可以取到凭证但校验失败时返回 {@code null}，不向调用方区分「签名错」「已过期」
 * 「设备已撤销」，避免成为探测接口。</p>
 */
@Component
public class RemoteCredentialResolver {

    /** 鉴权请求头名：REST 过滤器与 WS 握手拦截器共用同一常量。 */
    public static final String AUTHORIZATION_HEADER = "Authorization";
    private static final String BEARER_PREFIX = "Bearer ";

    /** 媒体地址无法带请求头，查询参数是浏览器语义下唯一的传递方式。 */
    public static final String ACCESS_TOKEN_PARAM = "access_token";

    /** WebSocket 升级握手的一次性短命票据查询参数。 */
    public static final String WS_TICKET_PARAM = "ws_ticket";

    /** 鉴权通过后写入请求属性的设备标识；供控制器判断「这次请求是谁发的」。 */
    public static final String DEVICE_ID_ATTRIBUTE = "lingxi.remote.deviceId";

    private final RemoteTokenService tokenService;
    private final RemoteDeviceRepository deviceRepository;
    private final WsTicketService wsTicketService;

    public RemoteCredentialResolver(RemoteTokenService tokenService,
                                    RemoteDeviceRepository deviceRepository,
                                    WsTicketService wsTicketService) {
        this.tokenService = tokenService;
        this.deviceRepository = deviceRepository;
        this.wsTicketService = wsTicketService;
    }

    /**
     * 解析并校验凭证：签名有效、未过期，且设备仍在台账中。
     *
     * @param authorizationHeader {@code Authorization} 头的原始值，可为 null
     * @param queryToken          {@code access_token} 查询参数的值，可为 null；
     *                            不允许查询凭证的场景传 null 即可
     * @return 通过全部判据时为对应设备，否则为 null
     */
    public RemoteToken resolve(String authorizationHeader, String queryToken) {
        String raw = bearerToken(authorizationHeader);
        if (raw == null) {
            raw = queryToken;
        }
        if (raw == null || raw.isBlank()) {
            return null;
        }
        RemoteToken token;
        try {
            token = tokenService.resolve(raw.trim());
        } catch (RuntimeException e) {
            // 签名不符 / 过期 / 结构非法都归到「无效凭证」，不向调用方泄露是哪一种。
            return null;
        }
        return token == null || deviceRepository.findById(token.deviceId()).isEmpty() ? null : token;
    }

    /**
     * 解析并校验 WebSocket 升级握手凭证。
     *
     * <p>若携带 {@code ws_ticket}，则优先原子消费一次性票据并回查设备台账确认未被撤销；
     * 否则回退到 {@link #resolve(String, String)} 以兼容现有 {@code Authorization} 与 {@code access_token} 通道。</p>
     *
     * @param authorizationHeader {@code Authorization} 请求头
     * @param queryToken          {@code access_token} 查询参数
     * @param wsTicket            {@code ws_ticket} 查询参数
     * @param expectedScope       当前升级路径对应的作用域
     * @return 通过鉴权时返回设备身份；否则返回 {@code null}
     */
    public RemoteToken resolveWsUpgrade(String authorizationHeader, String queryToken,
                                        String wsTicket, String expectedScope) {
        if (wsTicket != null && !wsTicket.isBlank()) {
            String deviceId = wsTicketService.consume(wsTicket.trim(), expectedScope);
            if (deviceId == null || deviceId.isBlank()) {
                return null;
            }
            RemoteDevice device = deviceRepository.findById(deviceId).orElse(null);
            if (device == null) {
                return null;
            }
            return new RemoteToken(device.deviceId(), device.name(), device.kind());
        }
        return resolve(authorizationHeader, queryToken);
    }

    /**
     * 当前请求所属设备标识。
     *
     * <p>SSE 连接在请求线程里创建，而它之后只存在于此连接自己的回调中 —— 推送通道要在这种
     * 没有凭证的长连接上记下「是谁订的」，只能在这里把过滤器写进请求属性的设备标识取出来。
     * 不在请求线程（内部触发的建连）时返回 {@code null}，那类连接无从归属，不参与撤销时的摘除。</p>
     *
     * @return 设备标识；取不到时为 {@code null}
     */
    public static String currentDeviceId() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        return attributes instanceof ServletRequestAttributes servlet
                ? deviceIdOf(servlet.getRequest())
                : null;
    }

    /**
     * 从请求属性读取鉴权阶段写入的设备标识。
     *
     * @param request Servlet 请求
     * @return 设备标识；未注入或空白时为 {@code null}
     */
    public static String deviceIdOf(HttpServletRequest request) {
        return request == null ? null : nonBlankDevice(request.getAttribute(DEVICE_ID_ATTRIBUTE));
    }

    /**
     * 从 WebSocket 会话属性读取设备标识。
     *
     * @param attributes 握手阶段写入的会话属性
     * @return 设备标识；未注入或空白时为 {@code null}
     */
    public static String deviceIdOf(Map<String, Object> attributes) {
        return attributes == null ? null : nonBlankDevice(attributes.get(DEVICE_ID_ATTRIBUTE));
    }

    private static String nonBlankDevice(Object value) {
        return value instanceof String deviceId && !deviceId.isBlank() ? deviceId : null;
    }

    /** 从 {@code key=value&...} 形式的查询串里取指定参数；取不到或值为空返回 null。 */
    public static String queryParam(String query, String name) {
        if (query == null || query.isBlank()) {
            return null;
        }
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && name.equals(pair.substring(0, eq))) {
                String value = pair.substring(eq + 1);
                return value.isBlank() ? null : value;
            }
        }
        return null;
    }

    /** 只认 {@code Bearer } 前缀；其余形态一律当作没有凭证。 */
    private static String bearerToken(String header) {
        if (header == null || !header.startsWith(BEARER_PREFIX)) {
            return null;
        }
        String value = header.substring(BEARER_PREFIX.length()).trim();
        return value.isEmpty() ? null : value;
    }
}
