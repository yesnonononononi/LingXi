package com.summit.dp.remote.application;

import com.summit.dp.shared.exception.ClientException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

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

    public RemoteAttemptLimiter(RemoteAccessProperties properties) {
        this.properties = properties;
    }

    /**
     * 占用一次尝试额度；来源仍处于锁定期、或此前的尝试已用满配额时直接拒绝。
     *
     * <p>前 {@code pairing-max-failures} 次尝试都能真正走到校验：配额是「连续失败上限」，
     * 不是「第 N 次直接拒绝」—— 否则一个只是多打错一次的正常用户会被自己锁在门外。
     *
     * @param clientAddress 来源地址
     * @throws ClientException 该来源已被锁定，或本次尝试使其达到失败上限
     */
    public void beginAttempt(String clientAddress) {
        Instant now = Instant.now();
        Attempt updated = attempts.compute(clientAddress, (key, previous) -> charge(clientAddress, previous, now));
        if (updated.lockedUntil() != null && updated.lockedUntil().isAfter(now)) {
            throw new ClientException("失败次数过多，请 "
                    + Math.max(1, (updated.lockedUntil().getEpochSecond() - now.getEpochSecond()) / 60 + 1)
                    + " 分钟后再试");
        }
    }

    /** 成功后清零，避免正常用户被历史失败攒到锁定。 */
    public void reset(String clientAddress) {
        attempts.remove(clientAddress);
    }

    /** 计数 +1；本次之前已用满配额即进入锁定期。 */
    private Attempt charge(String clientAddress, Attempt previous, Instant now) {
        if (previous != null && previous.lockedUntil() != null && previous.lockedUntil().isAfter(now)) {
            return previous;
        }
        int used = previous == null ? 0 : previous.failures();
        if (used >= properties.pairingMaxFailures()) {
            log.warn("远程接入：来源 {} 连续尝试 {} 次未成功，锁定 {}", clientAddress, used + 1,
                    properties.pairingLockDuration());
            return new Attempt(used + 1, now.plus(properties.pairingLockDuration()));
        }
        return new Attempt(used + 1, null);
    }

    /** 来源地址的失败窗口；{@code lockedUntil} 为 null 表示尚未锁定。 */
    private record Attempt(int failures, Instant lockedUntil) {
    }
}
