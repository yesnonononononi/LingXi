package com.summit.dp.acp.application;

import com.summit.dp.acp.domain.AcpPeer;
import com.summit.dp.acp.domain.AcpPeerHealth;
import com.summit.dp.acp.domain.AcpPeerRepository;
import com.summit.dp.shared.exception.ClientException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 外部 ACP Peer 登记册服务：负责 CRUD、外部自登记、活跃 SSE 心跳复用与失败指数退避探活。
 *
 * <p>健康状态仅驻留内存，不写入 {@code acp-peers.json}，避免探活高频刷盘。
 * 当某节点存在活跃 SSE 流时，事件回流直接刷新 {@link #markAlive}，空闲定时探活自动跳过。</p>
 */
@Slf4j
@Service
public class AcpPeerRegistryService {

    private static final Duration HEALTHY_PROBE_INTERVAL = Duration.ofSeconds(30);
    private static final long INITIAL_BACKOFF_SECONDS = 2L;
    private static final long MAX_BACKOFF_SECONDS = 30L;
    private static final int OFFLINE_FAILURE_THRESHOLD = 3;

    private final AcpPeerRepository repository;
    private final ObjectProvider<AcpHealthProber> proberProvider;
    private final Map<String, AcpPeerHealth> healthByKey = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> activeStreamsByKey = new ConcurrentHashMap<>();

    public AcpPeerRegistryService(AcpPeerRepository repository,
                                  ObjectProvider<AcpHealthProber> proberProvider) {
        this.repository = repository;
        this.proberProvider = proberProvider;
    }

    public record PeerView(
            Long id,
            String peerKey,
            String name,
            String baseUrl,
            String description,
            boolean hasAuthToken,
            boolean enabled,
            String source,
            AcpPeerHealth.Status status,
            Instant lastSeenAt,
            int consecutiveFailures,
            Instant nextProbeAt,
            String lastError,
            int activeStreams
    ) {
    }

    public record CreatePeerCommand(
            String peerKey,
            String name,
            String baseUrl,
            String description,
            String authToken,
            Boolean enabled
    ) {
    }

    public record RegisterPeerCommand(
            String peerKey,
            String name,
            String baseUrl,
            String description,
            String authToken
    ) {
    }

    public List<PeerView> listViews() {
        return repository.findAll().stream().map(this::toView).toList();
    }

    public List<AcpPeer> listDelegatablePeers() {
        return repository.findAll().stream()
                .filter(AcpPeer::isEnabled)
                .filter(peer -> healthOf(peer.getPeerKey()).isOnline())
                .toList();
    }

    public Optional<AcpPeer> findByPeerKey(String peerKey) {
        return repository.findByPeerKey(peerKey);
    }

    public AcpPeerHealth healthOf(String peerKey) {
        String key = AcpPeer.normalizePeerKey(peerKey);
        return key.isEmpty() ? AcpPeerHealth.unknown()
                : healthByKey.getOrDefault(key, AcpPeerHealth.unknown());
    }

    public PeerView create(CreatePeerCommand cmd) {
        String baseUrl = requireBaseUrl(cmd.baseUrl());
        String name = requireName(cmd.name(), cmd.peerKey());
        String peerKey = resolvePeerKey(cmd.peerKey(), name);
        if (repository.findByPeerKey(peerKey).isPresent()) {
            throw new ClientException("外部 Agent 标识已存在: " + peerKey);
        }
        AcpPeer saved = repository.savePeer(AcpPeer.builder()
                .peerKey(peerKey)
                .name(name)
                .baseUrl(baseUrl)
                .description(trimToEmpty(cmd.description()))
                .authToken(trimToNull(cmd.authToken()))
                .enabled(cmd.enabled() == null ? Boolean.TRUE : cmd.enabled())
                .source(AcpPeer.SOURCE_MANUAL)
                .build());
        probePeer(saved);
        return toView(saved);
    }

    public PeerView update(Long id, CreatePeerCommand cmd) {
        AcpPeer existing = repository.findPeerById(id)
                .orElseThrow(() -> new ClientException("未找到外部 Agent: " + id));
        String oldKey = existing.getPeerKey();
        String newBaseUrl = cmd.baseUrl() == null || cmd.baseUrl().isBlank()
                ? existing.getBaseUrl() : requireBaseUrl(cmd.baseUrl());
        String newName = cmd.name() == null || cmd.name().isBlank()
                ? existing.getName() : cmd.name().trim();
        String newKey = cmd.peerKey() == null || cmd.peerKey().isBlank()
                ? oldKey : AcpPeer.normalizePeerKey(cmd.peerKey());
        if (!newKey.equals(oldKey) && repository.findByPeerKey(newKey).isPresent()) {
            throw new ClientException("外部 Agent 标识已存在: " + newKey);
        }
        AcpPeer updated = repository.savePeer(existing.toBuilder()
                .peerKey(newKey)
                .name(newName)
                .baseUrl(newBaseUrl)
                .description(cmd.description() != null ? cmd.description().trim() : existing.getDescription())
                .authToken(cmd.authToken() != null ? trimToNull(cmd.authToken()) : existing.getAuthToken())
                .enabled(cmd.enabled() != null ? cmd.enabled() : existing.getEnabled())
                .build());
        if (!newKey.equals(oldKey)) {
            healthByKey.remove(oldKey);
            activeStreamsByKey.remove(oldKey);
        }
        if (updated.isEnabled()) {
            probePeer(updated);
        }
        return toView(updated);
    }

    public PeerView toggleEnabled(Long id, boolean enabled) {
        AcpPeer existing = repository.findPeerById(id)
                .orElseThrow(() -> new ClientException("未找到外部 Agent: " + id));
        AcpPeer updated = repository.savePeer(existing.toBuilder().enabled(enabled).build());
        if (enabled) {
            probePeer(updated);
        }
        return toView(updated);
    }

    public void delete(Long id) {
        repository.findPeerById(id).ifPresent(peer -> {
            healthByKey.remove(peer.getPeerKey());
            activeStreamsByKey.remove(peer.getPeerKey());
        });
        repository.deletePeerById(id);
    }

    /**
     * 外部 Agent 自登记入口（幂等 upsert）：登记后立即标为 ONLINE 并清零退避。
     */
    public PeerView register(RegisterPeerCommand cmd) {
        String baseUrl = requireBaseUrl(cmd.baseUrl());
        String name = requireName(cmd.name(), cmd.peerKey());
        String peerKey = resolvePeerKey(cmd.peerKey(), name);

        AcpPeer existing = repository.findByPeerKey(peerKey)
                .or(() -> repository.findByBaseUrl(baseUrl))
                .orElse(null);

        AcpPeer toSave = existing == null
                ? AcpPeer.builder()
                        .peerKey(peerKey)
                        .name(name)
                        .baseUrl(baseUrl)
                        .description(trimToEmpty(cmd.description()))
                        .authToken(trimToNull(cmd.authToken()))
                        .enabled(Boolean.TRUE)
                        .source(AcpPeer.SOURCE_SELF_REGISTERED)
                        .build()
                : existing.toBuilder()
                        .name(name)
                        .baseUrl(baseUrl)
                        .description(cmd.description() != null && !cmd.description().isBlank()
                                ? cmd.description().trim() : existing.getDescription())
                        .authToken(cmd.authToken() != null && !cmd.authToken().isBlank()
                                ? cmd.authToken().trim() : existing.getAuthToken())
                        .source(AcpPeer.SOURCE_SELF_REGISTERED)
                        .build();

        AcpPeer saved = repository.savePeer(toSave);
        markAlive(saved.getPeerKey());
        log.info("外部 ACP Agent 已自登记: peerKey={}, baseUrl={}", saved.getPeerKey(), saved.getBaseUrl());
        return toView(saved);
    }

    public PeerView probeNow(Long id) {
        AcpPeer peer = repository.findPeerById(id)
                .orElseThrow(() -> new ClientException("未找到外部 Agent: " + id));
        probePeer(peer);
        return toView(peer);
    }

    /** 活跃 SSE 流开启时登记：流存续期间跳过空闲 HTTP 探活。 */
    public void onStreamOpened(String peerKey) {
        String key = AcpPeer.normalizePeerKey(peerKey);
        if (!key.isEmpty()) {
            activeStreamsByKey.computeIfAbsent(key, k -> new AtomicInteger(0)).incrementAndGet();
        }
    }

    /** 活跃 SSE 流关闭时释放计数。 */
    public void onStreamClosed(String peerKey) {
        String key = AcpPeer.normalizePeerKey(peerKey);
        AtomicInteger counter = activeStreamsByKey.get(key);
        if (counter != null && counter.decrementAndGet() <= 0) {
            counter.set(0);
        }
    }

    public boolean hasActiveStream(String peerKey) {
        AtomicInteger counter = activeStreamsByKey.get(AcpPeer.normalizePeerKey(peerKey));
        return counter != null && counter.get() > 0;
    }

    /** 探活成功或 SSE 收到事件/心跳时刷新存活态并清零退避。 */
    public void markAlive(String peerKey) {
        String key = AcpPeer.normalizePeerKey(peerKey);
        if (key.isEmpty()) {
            return;
        }
        Instant now = Instant.now();
        healthByKey.put(key, AcpPeerHealth.online(now, now.plus(HEALTHY_PROBE_INTERVAL)));
    }

    /** 探活或调用失败时推进指数退避（2s -> 4s -> 8s -> 16s -> 30s 封顶）。 */
    public void markFailure(String peerKey, String reason) {
        String key = AcpPeer.normalizePeerKey(peerKey);
        if (key.isEmpty()) {
            return;
        }
        Instant now = Instant.now();
        AcpPeerHealth prev = healthByKey.getOrDefault(key, AcpPeerHealth.unknown());
        int failures = prev.consecutiveFailures() + 1;
        long backoffSec = Math.min(MAX_BACKOFF_SECONDS,
                INITIAL_BACKOFF_SECONDS * (1L << Math.min(failures - 1, 4)));
        AcpPeerHealth.Status status = failures >= OFFLINE_FAILURE_THRESHOLD
                ? AcpPeerHealth.Status.OFFLINE
                : AcpPeerHealth.Status.DEGRADED;
        healthByKey.put(key, new AcpPeerHealth(
                status, prev.lastSeenAt(), failures, now.plusSeconds(backoffSec), reason));
    }

    @Scheduled(fixedDelay = 10_000L, initialDelay = 15_000L)
    public void scheduledProbeTick() {
        AcpHealthProber prober = proberProvider.getIfAvailable();
        if (prober == null) {
            return;
        }
        Instant now = Instant.now();
        for (AcpPeer peer : repository.findAll()) {
            if (!peer.isEnabled() || hasActiveStream(peer.getPeerKey())) {
                continue;
            }
            AcpPeerHealth health = healthOf(peer.getPeerKey());
            if (health.nextProbeAt() != null && now.isBefore(health.nextProbeAt())) {
                continue;
            }
            probePeer(peer);
        }
    }

    private void probePeer(AcpPeer peer) {
        AcpHealthProber prober = proberProvider.getIfAvailable();
        if (prober == null) {
            return;
        }
        String error = prober.probe(peer);
        if (error == null) {
            markAlive(peer.getPeerKey());
        } else {
            markFailure(peer.getPeerKey(), error);
        }
    }

    private PeerView toView(AcpPeer peer) {
        AcpPeerHealth health = healthOf(peer.getPeerKey());
        AtomicInteger streams = activeStreamsByKey.get(peer.getPeerKey());
        return new PeerView(
                peer.getId(),
                peer.getPeerKey(),
                peer.getName(),
                peer.getBaseUrl(),
                peer.getDescription(),
                peer.getAuthToken() != null && !peer.getAuthToken().isBlank(),
                peer.isEnabled(),
                peer.getSource(),
                health.status(),
                health.lastSeenAt(),
                health.consecutiveFailures(),
                health.nextProbeAt(),
                health.lastError(),
                streams == null ? 0 : Math.max(streams.get(), 0)
        );
    }

    private static String requireBaseUrl(String raw) {
        String normalized = AcpPeer.normalizeBaseUrl(raw);
        if (normalized.isEmpty() || (!normalized.startsWith("http://") && !normalized.startsWith("https://"))) {
            throw new ClientException("baseUrl 必须以 http:// 或 https:// 开头");
        }
        return normalized;
    }

    private static String requireName(String name, String peerKey) {
        if (name != null && !name.isBlank()) {
            return name.trim();
        }
        if (peerKey != null && !peerKey.isBlank()) {
            return peerKey.trim();
        }
        throw new ClientException("外部 Agent 名称不能为空");
    }

    private static String resolvePeerKey(String rawKey, String fallbackName) {
        String normalized = AcpPeer.normalizePeerKey(rawKey == null || rawKey.isBlank() ? fallbackName : rawKey);
        if (normalized.isEmpty()) {
            throw new ClientException("外部 Agent 标识不能为空");
        }
        return normalized;
    }

    private static String trimToEmpty(String value) {
        return value == null ? "" : value.trim();
    }

    private static String trimToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }
}
