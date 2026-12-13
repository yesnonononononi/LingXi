package com.summit.dp.remote.application;

import com.summit.dp.shared.exception.ClientException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 握手挑战串：设备对一段一次性的随机文本签名，证明自己握有私钥。
 *
 * <p><b>为什么必须一次性</b>：签名本身可被旁观者重放，绑一个只能用一次的挑战串之后，
 * 重放的那份签名找不到对应的挑战记录，验签阶段就直接失败。</p>
 *
 * <p><b>为什么每个设备最多保留几个未过期的挑战</b>：挑战端点匿名开放，如果允许无限堆积，
 * 任何人都能把别人的有效挑战挤掉（拒绝服务）。这里选择<b>拒绝新挑战</b>而不是挤掉旧的：
 * 被挡住的是发起洪水的人，而受害设备手上那份仍然能用。代价是攻击者可以持续占用这三个槽位
 * 让正常设备 60 秒内换不到令牌 —— 令牌每天才需要换，这个代价可以接受。</p>
 */
@Slf4j
@Service
public class RemoteChallengeService {

    private static final int CHALLENGE_BYTES = 32;
    private static final int MAX_OUTSTANDING = 3;

    private final SecureRandom random = new SecureRandom();
    private final Map<String, Deque<Issued>> outstanding = new ConcurrentHashMap<>();
    private final RemoteAccessProperties properties;

    public RemoteChallengeService(RemoteAccessProperties properties) {
        this.properties = properties;
    }

    /**
     * 为指定设备签发一个挑战串。
     *
     * @throws ClientException 该设备未过期的挑战已达上限
     */
    public Issued issue(String deviceId) {
        Instant now = Instant.now();
        Instant expiresAt = now.plusSeconds(properties.challengeTtlSeconds());
        Deque<Issued> issued = outstanding.computeIfAbsent(deviceId, key -> new ArrayDeque<>());
        synchronized (issued) {
            issued.removeIf(item -> item.expiresAt().isBefore(now));
            if (issued.size() >= MAX_OUTSTANDING) {
                throw new ClientException("挑战申请过于频繁，请稍后再试");
            }
            Issued created = new Issued(randomChallenge(), expiresAt);
            issued.addLast(created);
            return created;
        }
    }

    /**
     * 取出并作废一个挑战串。
     *
     * @return 该挑战此前确实签给这个设备且未过期时为 true
     */
    public boolean consume(String deviceId, String challenge) {
        if (challenge == null || challenge.isBlank()) {
            return false;
        }
        Deque<Issued> issued = outstanding.get(deviceId);
        if (issued == null) {
            return false;
        }
        Instant now = Instant.now();
        synchronized (issued) {
            boolean matched = issued.removeIf(item -> item.value().equals(challenge) && !item.expiresAt().isBefore(now));
            if (issued.isEmpty()) {
                outstanding.remove(deviceId, issued);
            }
            return matched;
        }
    }

    private String randomChallenge() {
        byte[] bytes = new byte[CHALLENGE_BYTES];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /**
     * 一个已签发、未消费的挑战串。
     *
     * @param value     随机文本，设备对它签名
     * @param expiresAt 过期时刻
     */
    public record Issued(String value, Instant expiresAt) {
    }
}
