package com.summit.dp.acp.application;

import com.summit.dp.acp.domain.AcpPeer;
import com.summit.dp.acp.domain.AcpPeerHealth;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 外部 ACP Peer 运行期健康态：健康快照、指数退避与活跃 SSE 流计数。
 *
 * <p>全部为内存态，不写配置文件，避免探活高频刷盘。存在活跃 SSE 流的节点由事件回流
 * 刷新存活态，空闲探活按 {@link AcpPeerHealth#nextProbeAt()} 跳过。</p>
 */
@Component
public class AcpPeerHealthTracker implements AcpPeerHealthReporter {

    private static final Duration HEALTHY_PROBE_INTERVAL = Duration.ofSeconds(30);
    private static final long INITIAL_BACKOFF_SECONDS = 2L;
    private static final long MAX_BACKOFF_SECONDS = 30L;
    private static final int OFFLINE_FAILURE_THRESHOLD = 3;
    private static final int MAX_BACKOFF_DOUBLINGS = 4;

    private final Map<String, AcpPeerHealth> healthByKey = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> activeStreamsByKey = new ConcurrentHashMap<>();

    public AcpPeerHealth healthOf(String peerKey) {
        String key = AcpPeer.normalizePeerKey(peerKey);
        return key.isEmpty() ? AcpPeerHealth.unknown()
                : healthByKey.getOrDefault(key, AcpPeerHealth.unknown());
    }

    /** 探活成功或 SSE 收到事件/心跳时刷新存活态并清零退避。 */
    @Override
    public void markAlive(String peerKey) {
        String key = AcpPeer.normalizePeerKey(peerKey);
        if (key.isEmpty()) {
            return;
        }
        Instant now = Instant.now();
        healthByKey.put(key, AcpPeerHealth.online(now, now.plus(HEALTHY_PROBE_INTERVAL)));
    }

    /** 探活或调用失败时推进指数退避（2s -> 4s -> 8s -> 16s -> 30s 封顶）。 */
    @Override
    public void markFailure(String peerKey, String reason) {
        String key = AcpPeer.normalizePeerKey(peerKey);
        if (key.isEmpty()) {
            return;
        }
        Instant now = Instant.now();
        AcpPeerHealth prev = healthOf(key);
        int failures = prev.consecutiveFailures() + 1;
        long backoffSeconds = Math.min(MAX_BACKOFF_SECONDS,
                INITIAL_BACKOFF_SECONDS * (1L << Math.min(failures - 1, MAX_BACKOFF_DOUBLINGS)));
        AcpPeerHealth.Status status = failures >= OFFLINE_FAILURE_THRESHOLD
                ? AcpPeerHealth.Status.OFFLINE
                : AcpPeerHealth.Status.DEGRADED;
        healthByKey.put(key, new AcpPeerHealth(
                status, prev.lastSeenAt(), failures, now.plusSeconds(backoffSeconds), reason));
    }

    /** 活跃 SSE 流开启时登记：流存续期间跳过空闲探活。 */
    public void onStreamOpened(String peerKey) {
        String key = AcpPeer.normalizePeerKey(peerKey);
        if (!key.isEmpty()) {
            activeStreamsByKey.computeIfAbsent(key, ignored -> new AtomicInteger()).incrementAndGet();
        }
    }

    /** 活跃 SSE 流关闭时释放计数；归零即摘除条目。 */
    public void onStreamClosed(String peerKey) {
        activeStreamsByKey.computeIfPresent(AcpPeer.normalizePeerKey(peerKey),
                (key, counter) -> counter.decrementAndGet() > 0 ? counter : null);
    }

    public boolean hasActiveStream(String peerKey) {
        AtomicInteger counter = activeStreamsByKey.get(AcpPeer.normalizePeerKey(peerKey));
        return counter != null && counter.get() > 0;
    }

    public int activeStreamCount(String peerKey) {
        AtomicInteger counter = activeStreamsByKey.get(AcpPeer.normalizePeerKey(peerKey));
        return counter == null ? 0 : Math.max(counter.get(), 0);
    }

    /** 节点被删除或改标识时清掉它的健康态与流计数。 */
    public void forget(String peerKey) {
        String key = AcpPeer.normalizePeerKey(peerKey);
        if (!key.isEmpty()) {
            healthByKey.remove(key);
            activeStreamsByKey.remove(key);
        }
    }
}
