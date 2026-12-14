package com.summit.dp.remote.application;

import com.summit.dp.shared.exception.ClientException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 匿名端点的尝试限流。
 *
 * <p>设备接入码是 6 位数字，挑战端点对任何人开放 —— 没有限流就等于把穷举和刷量挂在公网上。
 * 状态在内存里，进程重启即清空：它不是业务事实，只是对瞬时行为的抑制。</p>
 *
 * <p><b>为什么要「先扣一次尝试、成功再退还」</b>：如果先查「有没有被锁」再去做耗时校验
 * （解析公钥、查库、验签），并发进来的请求会全部通过这道检查，之后才逐个记失败 ——
 * 同一窗口内的有效猜测量被放大到线程池规模倍。扣账与检查合成一次原子操作之后，
 * 窗口内能被校验的请求数就由配额本身决定。</p>
 *
 * <p>只按来源地址计数。按设备标识计数会给攻击者一个「锁定任意设备」的杠杆，
 * 而握手本身还要求设备私钥，爆破成本远高于接入码。</p>
 */
@Slf4j
@Component
public class RemoteAttemptLimiter {

    private final Map<String, Attempt> attempts = new ConcurrentHashMap<>();
    private final RemoteAccessProperties properties;
    private final Clock clock;

    @Autowired
    public RemoteAttemptLimiter(RemoteAccessProperties properties) {
        this(properties, Clock.systemUTC());
    }

    RemoteAttemptLimiter(RemoteAccessProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    /**
     * 锁定期内直接拒绝，不消费尝试额度。
     *
     * @param clientAddress 来源地址
     * @throws ClientException 该来源仍处于锁定期
     */
    public void ensureNotLocked(String clientAddress) {
        Attempt current = attempts.get(clientAddress);
        Instant now = clock.instant();
        if (current != null && current.lockedUntil() != null && current.lockedUntil().isAfter(now)) {
            throw lockedException(current.lockedUntil(), now);
        }
    }

    /**
     * 占用一次尝试额度；来源仍处于锁定期时直接拒绝。
     *
     * <p>前 {@code pairing-max-failures} 次尝试都能真正走到校验：达到上限的那一次
     * 在放行的同时立刻置位锁定期（并发第 N+1 次即刻被拒），若本次成功则由 {@link #reset}
     * 清除；锁定期满后的下一次尝试重新从 0 计数，避免永久锁死。</p>
     *
     * @param clientAddress 来源地址
     * @throws ClientException 该来源仍处于锁定期
     */
    public void beginAttempt(String clientAddress) {
        Instant now = clock.instant();
        Instant[] rejectedUntil = {null};
        attempts.compute(clientAddress, (key, previous) -> charge(clientAddress, previous, now, rejectedUntil));
        if (rejectedUntil[0] != null) {
            throw lockedException(rejectedUntil[0], now);
        }
    }

    /** 成功后清零，避免正常用户被历史失败攒到锁定。 */
    public void reset(String clientAddress) {
        attempts.remove(clientAddress);
    }

    /** 计数 +1；旧锁已过期时重新从 0 计起，达到上限即启动锁定期。 */
    private Attempt charge(String clientAddress, Attempt previous, Instant now, Instant[] rejectedUntil) {
        if (previous != null && previous.lockedUntil() != null && previous.lockedUntil().isAfter(now)) {
            rejectedUntil[0] = previous.lockedUntil();
            return previous;
        }
        int used = (previous == null || previous.lockedUntil() != null) ? 0 : previous.failures();
        int next = used + 1;
        if (next >= properties.pairingMaxFailures()) {
            log.warn("远程接入：来源 {} 连续尝试 {} 次未成功，锁定 {}", clientAddress, next,
                    properties.pairingLockDuration());
            return new Attempt(next, now.plus(properties.pairingLockDuration()));
        }
        return new Attempt(next, null);
    }

    private static ClientException lockedException(Instant lockedUntil, Instant now) {
        return new ClientException("失败次数过多，请 "
                + Math.max(1, (lockedUntil.getEpochSecond() - now.getEpochSecond()) / 60 + 1)
                + " 分钟后再试");
    }

    /** 来源地址的失败窗口；{@code lockedUntil} 为 null 表示尚未锁定。 */
    private record Attempt(int failures, Instant lockedUntil) {
    }
}
