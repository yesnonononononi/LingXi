package com.summit.dp.remote.application;

import com.summit.dp.shared.exception.ClientException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 匿名端点的失败限流。
 *
 * <p>设备接入码是 6 位数字，挑战端点对任何人开放 —— 没有限流就等于把穷举和刷量挂在公网上。
 * 状态在内存里，进程重启即清空：它不是业务事实，只是对瞬时行为的抑制。</p>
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
     * 锁定期内直接拒绝。
     *
     * @throws ClientException 该来源仍处于锁定期
     */
    public void ensureNotLocked(String clientAddress) {
        Attempt current = attempts.get(clientAddress);
        Instant now = Instant.now();
        if (current != null && current.lockedUntil() != null && current.lockedUntil().isAfter(now)) {
            throw new ClientException("失败次数过多，请 "
                    + Math.max(1, (current.lockedUntil().getEpochSecond() - now.getEpochSecond()) / 60 + 1)
                    + " 分钟后再试");
        }
    }

    /** 记一次失败；达到上限即锁定。 */
    public void recordFailure(String clientAddress) {
        Instant now = Instant.now();
        Attempt updated = attempts.compute(clientAddress, (key, previous) -> {
            int failures = (previous == null ? 0 : previous.failures()) + 1;
            if (failures >= properties.pairingMaxFailures()) {
                log.warn("远程接入：来源 {} 连续失败 {} 次，锁定 {}", clientAddress, failures,
                        properties.pairingLockDuration());
                return new Attempt(0, now.plus(properties.pairingLockDuration()));
            }
            return new Attempt(failures, previous == null ? null : previous.lockedUntil());
        });
        log.debug("远程接入：来源 {} 失败计数 {}", clientAddress, updated.failures());
    }

    /** 成功后清零，避免正常用户被历史失败攒到锁定。 */
    public void reset(String clientAddress) {
        attempts.remove(clientAddress);
    }

    /** 来源地址的失败窗口；{@code lockedUntil} 为 null 表示尚未锁定。 */
    private record Attempt(int failures, Instant lockedUntil) {
    }
}
