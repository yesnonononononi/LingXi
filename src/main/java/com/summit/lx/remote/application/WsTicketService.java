package com.summit.lx.remote.application;

import com.summit.lx.shared.exception.ClientException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * WebSocket 建连用的一次性短命票据服务。
 *
 * <p>浏览器 WebSocket API 无法自定义 {@code Authorization} 请求头，而写操作通道（如交互式终端）
 * 不得把长命 JWT 放到 URL 查询参数中。客户端先通过带 Bearer 凭证的 {@code POST /remote/ws-ticket}
 * 换取一次性票据，再以 {@code ?ws_ticket=...} 发起升级握手；票据一经消费即刻销毁。</p>
 */
@Service
public class WsTicketService {

    /** 支持的 WebSocket 票据作用域。 */
    public static final String SCOPE_TERMINAL = "terminal";
    public static final String SCOPE_AGENT = "agent";
    public static final Set<String> VALID_SCOPES = Set.of(SCOPE_TERMINAL, SCOPE_AGENT);

    /** 默认票据有效期（秒）。 */
    static final long DEFAULT_TTL_SECONDS = 30L;
    /** 内存中允许保留的在途票据上限，防止异常刷票撑大堆内存。 */
    static final int MAX_OUTSTANDING_TICKETS = 512;

    private static final int TICKET_BYTES = 32;
    private static final Map<String, String> PATH_SCOPES = Map.of(
            "/ws/terminal", SCOPE_TERMINAL,
            "/a/ws/agent", SCOPE_AGENT
    );

    private final SecureRandom random = new SecureRandom();
    private final Map<String, StoredTicket> tickets = new ConcurrentHashMap<>();
    private final Clock clock;
    private final Duration ttl;

    @Autowired
    public WsTicketService() {
        this(Clock.systemUTC(), Duration.ofSeconds(DEFAULT_TTL_SECONDS));
    }

    WsTicketService(Clock clock, Duration ttl) {
        this.clock = clock;
        this.ttl = ttl;
    }

    /**
     * 按请求路径推导 WebSocket 票据作用域。
     *
     * @param path 不含 contextPath 的请求路径
     * @return 对应作用域；不在白名单内时返回 {@code null}
     */
    public static String scopeForPath(String path) {
        return path == null ? null : PATH_SCOPES.get(path);
    }

    /**
     * 为已鉴权设备签发一张一次性票据。
     *
     * @param deviceId 设备标识；关闭接入层时可为 {@code null} 或空串
     * @param scope    票据作用域（{@link #VALID_SCOPES}）
     * @return 新签发的票据与过期信息
     */
    public IssuedTicket issue(String deviceId, String scope) {
        String normalizedScope = normalizeScope(scope);
        Instant now = clock.instant();
        if (tickets.size() >= MAX_OUTSTANDING_TICKETS) {
            purgeExpired(now);
            if (tickets.size() >= MAX_OUTSTANDING_TICKETS) {
                throw new ClientException("票据申请过于频繁，请稍后再试");
            }
        }
        String ticket = randomTicket();
        Instant expiresAt = now.plus(ttl);
        String owner = deviceId == null ? "" : deviceId.trim();
        tickets.put(ticket, new StoredTicket(owner, normalizedScope, expiresAt));
        return new IssuedTicket(ticket, expiresAt, ttl.toSeconds());
    }

    /**
     * 原子取出并销毁一张票据。
     *
     * @param ticket        待消费的票据值
     * @param expectedScope 期望的作用域
     * @return 校验通过时返回签发该票据的设备标识（关闭接入层时可能为空串）；失败返回 {@code null}
     */
    public String consume(String ticket, String expectedScope) {
        if (ticket == null || ticket.isBlank() || expectedScope == null || expectedScope.isBlank()) {
            return null;
        }
        StoredTicket stored = tickets.remove(ticket.trim());
        if (stored == null) {
            return null;
        }
        if (stored.expiresAt().isBefore(clock.instant())) {
            return null;
        }
        if (!expectedScope.equals(stored.scope())) {
            return null;
        }
        return stored.deviceId();
    }

    /** 校验并规整作用域；空白时拒绝，防止签发无边界票据。 */
    private static String normalizeScope(String scope) {
        String normalized = scope == null ? "" : scope.trim();
        if (!VALID_SCOPES.contains(normalized)) {
            throw new ClientException("不支持的 WebSocket 票据作用域: " + normalized);
        }
        return normalized;
    }

    private void purgeExpired(Instant now) {
        tickets.entrySet().removeIf(entry -> entry.getValue().expiresAt().isBefore(now));
    }

    private String randomTicket() {
        byte[] bytes = new byte[TICKET_BYTES];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /**
     * 内存中的票据记录。
     *
     * @param deviceId  签发设备标识
     * @param scope     允许的端点作用域
     * @param expiresAt 过期时刻
     */
    private record StoredTicket(String deviceId, String scope, Instant expiresAt) {
    }

    /**
     * 对外返回的新签发票据。
     *
     * @param ticket           一次性票据串
     * @param expiresAt        过期时刻
     * @param expiresInSeconds 有效秒数
     */
    public record IssuedTicket(String ticket, Instant expiresAt, long expiresInSeconds) {
    }
}
