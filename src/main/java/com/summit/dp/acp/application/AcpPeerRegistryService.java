package com.summit.dp.acp.application;

import com.summit.dp.acp.domain.AcpPeer;
import com.summit.dp.acp.domain.AcpPeerHealth;
import com.summit.dp.acp.domain.AcpPeerRepository;
import com.summit.dp.shared.exception.ClientException;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 外部 ACP Peer 登记册服务：负责 CRUD、外部自登记与到期探活的编排；健康态与活跃流计数
 * 由 {@link AcpPeerHealthTracker} 持有。
 *
 * <p>探活跑在自有的守护线程 + 虚拟线程上，不占用 Spring 默认的单线程 {@code @Scheduled} 池，
 * 避免离线节点的同步 HTTP 等待拖住全应用的其它定时任务。</p>
 */
@Slf4j
@Service
public class AcpPeerRegistryService {

    private static final long PROBE_TICK_SECONDS = 10L;
    private static final long PROBE_INITIAL_DELAY_SECONDS = 15L;

    private final AcpPeerRepository repository;
    private final AcpHealthProber prober;
    private final AcpPeerHealthTracker tracker;
    private final Set<String> probing = ConcurrentHashMap.newKeySet();
    private final ScheduledExecutorService probeTicker = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("acp-peer-probe").factory());
    private final ExecutorService probeWorkers = Executors.newVirtualThreadPerTaskExecutor();

    public AcpPeerRegistryService(AcpPeerRepository repository,
                                  AcpHealthProber prober,
                                  AcpPeerHealthTracker tracker) {
        this.repository = repository;
        this.prober = prober;
        this.tracker = tracker;
        probeTicker.scheduleWithFixedDelay(this::probeDuePeers,
                PROBE_INITIAL_DELAY_SECONDS, PROBE_TICK_SECONDS, TimeUnit.SECONDS);
    }

    @PreDestroy
    public void shutdown() {
        probeTicker.shutdownNow();
        probeWorkers.shutdownNow();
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

    /** 已登记、已启用且在线的外部节点：根执行据此决定是否开放委派能力。 */
    public List<AcpPeer> listDelegatablePeers() {
        return repository.findAll().stream().filter(this::delegatable).toList();
    }

    public Optional<AcpPeer> findByPeerKey(String peerKey) {
        return repository.findByPeerKey(peerKey);
    }

    public AcpPeerHealth healthOf(String peerKey) {
        return tracker.healthOf(peerKey);
    }

    /**
     * 可委派准入的唯一判据：已登记、已启用、在线。委派编排与前端都走这里，
     * 不满足时抛出带可执行原因说明的 {@link ClientException}。
     */
    public AcpPeer requireDelegatable(String rawPeerKey) {
        AcpPeer peer = repository.findByPeerKey(rawPeerKey)
                .orElseThrow(() -> new ClientException("未找到已登记的外部 Agent: " + rawPeerKey));
        if (!peer.isEnabled()) {
            throw new ClientException("外部 Agent 已被禁用，无法委派: " + peer.getPeerKey());
        }
        AcpPeerHealth health = tracker.healthOf(peer.getPeerKey());
        if (!delegatable(peer)) {
            throw new ClientException("外部 Agent 当前不在线（状态: " + health.status()
                    + "），请先在「外部连接」确认连通: " + peer.getPeerKey());
        }
        return peer;
    }

    /** 委派准入判据：已启用且健康态为 ONLINE，列名单与单点校验共用。 */
    private boolean delegatable(AcpPeer peer) {
        return peer.isEnabled() && tracker.healthOf(peer.getPeerKey()).isOnline();
    }

    public PeerView create(CreatePeerCommand cmd) {
        String baseUrl = requireBaseUrl(cmd.baseUrl());
        String name = requireName(cmd.name(), cmd.peerKey());
        String peerKey = resolvePeerKey(cmd.peerKey(), name);
        if (repository.findByPeerKey(peerKey).isPresent()) {
            throw new ClientException("外部 Agent 标识已存在: " + peerKey);
        }
        AcpPeer saved = saveAndReload(AcpPeer.builder()
                .peerKey(peerKey)
                .name(name)
                .baseUrl(baseUrl)
                .description(trimToEmpty(cmd.description()))
                .authToken(trimToNull(cmd.authToken()))
                .enabled(cmd.enabled() == null || cmd.enabled())
                .source(AcpPeer.SOURCE_MANUAL)
                .build());
        probePeer(saved);
        return toView(saved);
    }

    public PeerView update(Long id, CreatePeerCommand cmd) {
        AcpPeer existing = repository.findById(id)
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
        AcpPeer updated = saveAndReload(existing.toBuilder()
                .peerKey(newKey)
                .name(newName)
                .baseUrl(newBaseUrl)
                .description(cmd.description() != null ? cmd.description().trim() : existing.getDescription())
                .authToken(cmd.authToken() != null ? trimToNull(cmd.authToken()) : existing.getAuthToken())
                .enabled(cmd.enabled() != null ? cmd.enabled() : existing.isEnabled())
                .build());
        if (!newKey.equals(oldKey)) {
            tracker.forget(oldKey);
        }
        if (updated.isEnabled()) {
            probePeer(updated);
        } else {
            tracker.forget(updated.getPeerKey());
        }
        return toView(updated);
    }

    public PeerView toggleEnabled(Long id, boolean enabled) {
        AcpPeer existing = repository.findById(id)
                .orElseThrow(() -> new ClientException("未找到外部 Agent: " + id));
        AcpPeer updated = saveAndReload(existing.toBuilder().enabled(enabled).build());
        if (enabled) {
            probePeer(updated);
        } else {
            tracker.forget(updated.getPeerKey());
        }
        return toView(updated);
    }

    public void delete(Long id) {
        repository.findById(id).ifPresent(peer -> {
            tracker.forget(peer.getPeerKey());
            repository.delete(peer);
        });
    }

    /**
     * 外部 Agent 自登记入口（幂等 upsert）：落盘后立即真实探活，探活通过才标为 ONLINE。
     *
     * <p>手动登记的条目归用户所有：自登记不能顶替或改写它（按 peerKey 或 baseUrl 命中即拒绝）。</p>
     */
    public PeerView register(RegisterPeerCommand cmd) {
        String baseUrl = requireBaseUrl(cmd.baseUrl());
        String name = requireName(cmd.name(), cmd.peerKey());
        String peerKey = resolvePeerKey(cmd.peerKey(), name);

        AcpPeer existing = repository.findByPeerKey(peerKey)
                .or(() -> repository.findByBaseUrl(baseUrl))
                .orElse(null);
        if (existing != null && !AcpPeer.SOURCE_SELF_REGISTERED.equals(existing.getSource())) {
            throw new ClientException("该标识或地址已被手动登记的外部 Agent 占用: " + existing.getPeerKey());
        }

        AcpPeer toSave = existing == null
                ? AcpPeer.builder()
                        .peerKey(peerKey)
                        .name(name)
                        .baseUrl(baseUrl)
                        .description(trimToEmpty(cmd.description()))
                        .authToken(trimToNull(cmd.authToken()))
                        .enabled(true)
                        .source(AcpPeer.SOURCE_SELF_REGISTERED)
                        .build()
                : existing.toBuilder()
                        .peerKey(existing.getPeerKey())
                        .name(name)
                        .baseUrl(baseUrl)
                        .description(cmd.description() != null && !cmd.description().isBlank()
                                ? cmd.description().trim() : existing.getDescription())
                        .authToken(cmd.authToken() != null && !cmd.authToken().isBlank()
                                ? cmd.authToken().trim() : existing.getAuthToken())
                        .build();

        AcpPeer saved = saveAndReload(toSave);
        probePeer(saved);
        log.info("外部 ACP Agent 已自登记: peerKey={}, baseUrl={}, status={}",
                saved.getPeerKey(), saved.getBaseUrl(), tracker.healthOf(saved.getPeerKey()).status());
        return toView(saved);
    }

    public PeerView probeNow(Long id) {
        AcpPeer peer = repository.findById(id)
                .orElseThrow(() -> new ClientException("未找到外部 Agent: " + id));
        probePeer(peer);
        return toView(peer);
    }

    /** 探活轮次：定时器与运维手动触发都走这一入口，就绪的节点各占一条虚拟线程并行探活。 */
    public void probeDuePeers() {
        try {
            Instant now = Instant.now();
            for (AcpPeer peer : repository.findAll()) {
                scheduleProbeIfDue(peer, now);
            }
        } catch (Exception e) {
            log.warn("外部 ACP Agent 探活轮次异常: {}", e.toString(), e);
        }
    }

    private void scheduleProbeIfDue(AcpPeer peer, Instant now) {
        if (!peer.isEnabled() || tracker.hasActiveStream(peer.getPeerKey())) {
            return;
        }
        AcpPeerHealth health = tracker.healthOf(peer.getPeerKey());
        if (health.nextProbeAt() != null && now.isBefore(health.nextProbeAt())) {
            return;
        }
        String peerKey = peer.getPeerKey();
        if (!probing.add(peerKey)) {
            return;
        }
        probeWorkers.submit(() -> {
            try {
                probePeer(peer);
            } catch (Exception e) {
                log.warn("外部 ACP Agent 探活失败: peerKey={}, error={}", peerKey, e.toString());
            } finally {
                probing.remove(peerKey);
            }
        });
    }

    private void probePeer(AcpPeer peer) {
        String error = prober.probe(peer);
        if (error == null) {
            tracker.markAlive(peer.getPeerKey());
        } else {
            tracker.markFailure(peer.getPeerKey(), error);
        }
    }

    private AcpPeer saveAndReload(AcpPeer peer) {
        repository.save(peer);
        return repository.findByPeerKey(peer.getPeerKey())
                .orElseThrow(() -> new IllegalStateException("外部 Agent 保存后未能读回: " + peer.getPeerKey()));
    }

    private PeerView toView(AcpPeer peer) {
        AcpPeerHealth health = tracker.healthOf(peer.getPeerKey());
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
                tracker.activeStreamCount(peer.getPeerKey())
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
