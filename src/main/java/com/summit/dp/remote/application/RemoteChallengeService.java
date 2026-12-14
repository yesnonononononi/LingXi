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
 *
 * <p><b>为什么整个表也要有上限</b>：这个接口对任意 deviceId 都照发挑战（防枚举），
 * 因此表键由请求方决定。只按设备限三个还不够 —— 换着 deviceId 发就能让表无界增长，
 * 最终把堆打爆。设备标识按台账列宽截断，表同时受容量与过期回收约束。</p>
 *
 * <p><b>为什么增删都必须走 {@code compute}</b>：{@code computeIfAbsent} 之后再到桶上同步，
 * 会在「拿到桶」与「进入桶锁」之间留一个窗口：此时并发的 {@code consume} 可能把桶从表里摘掉，
 * 随后 {@code issue} 往这个已成孤儿的桶里写挑战，握手方按 deviceId 回查必然找不到它。</p>
 */
@Slf4j
@Service
public class RemoteChallengeService {

    private static final int CHALLENGE_BYTES = 32;
    private static final int MAX_OUTSTANDING_PER_DEVICE = 3;
    /** 台账 device_id 列宽；更长的标识截断成同一把键，避免请求方用超长键撑大内存。 */
    private static final int MAX_DEVICE_ID_LENGTH = 64;
    /** 同时在册的设备键上限：远端设备数是个位数，几百个已经远超真实用量。 */
    private static final int MAX_TRACKED_DEVICES = 512;

    private final SecureRandom random = new SecureRandom();
    private final Map<String, Deque<Issued>> outstanding = new ConcurrentHashMap<>();
    private final RemoteAccessProperties properties;

    public RemoteChallengeService(RemoteAccessProperties properties) {
        this.properties = properties;
    }

    /**
     * 为指定设备签发一个挑战串。
     *
     * @throws ClientException 该设备未过期的挑战已达上限，或在册设备键已达上限
     */
    public Issued issue(String deviceId) {
        Instant now = Instant.now();
        String key = trackingKey(deviceId);
        // 新键才需要判容量：已在册的键走的还是它自己那个桶。
        if (!outstanding.containsKey(key) && outstanding.size() >= MAX_TRACKED_DEVICES) {
            purgeExpired();
            if (outstanding.size() >= MAX_TRACKED_DEVICES) {
                throw new ClientException("挑战申请过于频繁，请稍后再试");
            }
        }
        Issued created = new Issued(randomChallenge(), now.plusSeconds(properties.challengeTtlSeconds()));
        outstanding.compute(key, (ignored, existing) -> {
            Deque<Issued> issued = existing == null ? new ArrayDeque<>() : existing;
            issued.removeIf(item -> item.expiresAt().isBefore(now));
            if (issued.size() >= MAX_OUTSTANDING_PER_DEVICE) {
                throw new ClientException("挑战申请过于频繁，请稍后再试");
            }
            issued.addLast(created);
            return issued;
        });
        return created;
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
        Instant now = Instant.now();
        boolean[] matched = {false};
        outstanding.compute(trackingKey(deviceId), (ignored, existing) -> {
            if (existing == null) {
                return null;
            }
            matched[0] = existing.removeIf(item -> item.value().equals(challenge) && !item.expiresAt().isBefore(now));
            return existing.isEmpty() ? null : existing;
        });
        return matched[0];
    }

    /** 设备键：截断到台账列宽，空白与 null 归到同一个空键。 */
    private static String trackingKey(String deviceId) {
        String key = deviceId == null ? "" : deviceId.trim();
        return key.length() > MAX_DEVICE_ID_LENGTH ? key.substring(0, MAX_DEVICE_ID_LENGTH) : key;
    }

    /** 回收全部已过期的挑战与空桶；键数量超限时才会走到这里。 */
    private void purgeExpired() {
        Instant now = Instant.now();
        for (String key : outstanding.keySet()) {
            outstanding.computeIfPresent(key, (ignored, issued) -> {
                issued.removeIf(item -> item.expiresAt().isBefore(now));
                return issued.isEmpty() ? null : issued;
            });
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
