package com.summit.lx.acp.application;

import com.summit.lx.acp.domain.AcpPeer;
import com.summit.lx.acp.domain.AcpPeerRepository;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.acp.application.port.AcpClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * 外部标准 ACP Agent 登记册服务：负责 stdio ACP Agent 配置的 CRUD 与按需手动握手测试。
 *
 * <p>stdio 子进程按需拉起、按会话复用，不再维护后台 HTTP 心跳轮询和远端自登记。</p>
 */
@Slf4j
@Service
public class AcpPeerRegistryService {

    public enum ProbeStatus {
        UNKNOWN,
        READY,
        ERROR
    }

    private record ProbeSnapshot(
            ProbeStatus status,
            Instant probedAt,
            Integer protocolVersion,
            String agentName,
            String agentVersion,
            String currentModel,
            List<AcpClient.ModelOption> availableModels,
            Boolean supportsImage,
            Boolean supportsMcpHttp,
            Boolean supportsLoadSession,
            Boolean supportsResumeSession,
            Boolean supportsForkSession,
            String lastError
    ) {
        static ProbeSnapshot unknown() {
            return new ProbeSnapshot(ProbeStatus.UNKNOWN, null, null, null, null, null, List.of(),
                    null, null, null, null, null, null);
        }
    }

    private final AcpPeerRepository repository;
    private final AcpClient acpClient;
    private final ExternalAgentSyncService externalAgentSyncService;
    private final Map<String, ProbeSnapshot> lastProbeByKey = new ConcurrentHashMap<>();

    @Autowired
    public AcpPeerRegistryService(AcpPeerRepository repository,
                                  @Autowired(required = false) AcpClient acpClient,
                                  @Autowired(required = false) ExternalAgentSyncService externalAgentSyncService) {
        this.repository = repository;
        this.acpClient = acpClient;
        this.externalAgentSyncService = externalAgentSyncService;
    }

    public AcpPeerRegistryService(AcpPeerRepository repository, AcpClient acpClient) {
        this(repository, acpClient, null);
    }

    public record PeerView(
            Long id,
            String peerKey,
            String name,
            String command,
            List<String> args,
            Map<String, String> env,
            String description,
            String defaultModel,
            String permissionPolicy,
            boolean enabled,
            ProbeStatus probeStatus,
            Instant lastProbedAt,
            Integer protocolVersion,
            String agentName,
            String agentVersion,
            String currentModel,
            List<AcpClient.ModelOption> availableModels,
            Boolean supportsImage,
            Boolean supportsMcpHttp,
            Boolean supportsLoadSession,
            Boolean supportsResumeSession,
            Boolean supportsForkSession,
            String lastError
    ) {
    }

    public record SavePeerCommand(
            String peerKey,
            String name,
            String command,
            List<String> args,
            Map<String, String> env,
            String description,
            String defaultModel,
            String permissionPolicy,
            Boolean enabled
    ) {
    }

    public List<PeerView> listViews() {
        return repository.findAll().stream().map(this::toView).toList();
    }

    /** 已登记、已启用且配置了启动命令的外部标准 ACP Agent：根执行据此决定是否开放委派能力。 */
    public List<AcpPeer> listDelegatablePeers() {
        return repository.findAll().stream().filter(this::delegatable).toList();
    }

    public Optional<AcpPeer> findByPeerKey(String peerKey) {
        return repository.findByPeerKey(peerKey);
    }

    /**
     * 可委派准入的唯一判据：已登记、已启用且配置了启动命令。
     */
    public AcpPeer requireDelegatable(String rawPeerKey) {
        AcpPeer peer = repository.findByPeerKey(rawPeerKey)
                .orElseThrow(() -> new ClientException("未找到已登记的外部 ACP Agent: " + rawPeerKey));
        if (!peer.isEnabled()) {
            throw new ClientException("外部 ACP Agent 已被禁用，无法委派: " + peer.getPeerKey());
        }
        if (peer.getCommand() == null || peer.getCommand().isBlank()) {
            throw new ClientException("外部 ACP Agent 未配置启动命令，无法委派: " + peer.getPeerKey());
        }
        return peer;
    }

    private boolean delegatable(AcpPeer peer) {
        return peer.isEnabled() && peer.getCommand() != null && !peer.getCommand().isBlank();
    }

    public PeerView create(SavePeerCommand cmd) {
        String command = requireCommand(cmd.command());
        String name = requireName(cmd.name(), cmd.peerKey());
        String peerKey = resolvePeerKey(cmd.peerKey(), name);
        if (repository.findByPeerKey(peerKey).isPresent()) {
            throw new ClientException("外部 ACP Agent 标识已存在: " + peerKey);
        }
        AcpPeer saved = insertAndReload(AcpPeer.builder()
                .peerKey(peerKey)
                .name(name)
                .command(command)
                .args(normalizeArgs(cmd.args()))
                .env(normalizeEnv(cmd.env()))
                .description(trimToEmpty(cmd.description()))
                .defaultModel(trimToNull(cmd.defaultModel()))
                .permissionPolicy(AcpPeer.PermissionPolicy.fromString(cmd.permissionPolicy()))
                .enabled(cmd.enabled() == null || cmd.enabled())
                .build());
        syncExternalAgent(null, saved);
        return toView(saved);
    }

    public PeerView update(Long id, SavePeerCommand cmd) {
        AcpPeer existing = repository.findById(id)
                .orElseThrow(() -> new ClientException("未找到外部 ACP Agent: " + id));
        String oldKey = existing.getPeerKey();
        String newCommand = cmd.command() == null || cmd.command().isBlank()
                ? existing.getCommand() : requireCommand(cmd.command());
        String newName = cmd.name() == null || cmd.name().isBlank()
                ? existing.getName() : cmd.name().trim();
        String newKey = cmd.peerKey() == null || cmd.peerKey().isBlank()
                ? oldKey : resolvePeerKey(cmd.peerKey(), newName);
        if (!newKey.equals(oldKey) && repository.findByPeerKey(newKey).isPresent()) {
            throw new ClientException("外部 ACP Agent 标识已存在: " + newKey);
        }
        List<String> newArgs = cmd.args() != null ? normalizeArgs(cmd.args()) : existing.safeArgs();
        Map<String, String> newEnv = cmd.env() != null ? normalizeEnv(cmd.env()) : existing.safeEnv();
        boolean launchConfigChanged = !newKey.equals(oldKey)
                || !newCommand.equals(existing.getCommand())
                || !newArgs.equals(existing.safeArgs())
                || !newEnv.equals(existing.safeEnv());
        String newDefaultModel = cmd.defaultModel() != null ? trimToNull(cmd.defaultModel()) : existing.effectiveDefaultModel();
        AcpPeer.PermissionPolicy newPermissionPolicy = cmd.permissionPolicy() != null
                ? AcpPeer.PermissionPolicy.fromString(cmd.permissionPolicy())
                : existing.effectivePermissionPolicy();
        boolean newEnabled = cmd.enabled() != null ? cmd.enabled() : existing.isEnabled();
        boolean runtimeConfigChanged = launchConfigChanged
                || !java.util.Objects.equals(newDefaultModel, existing.effectiveDefaultModel())
                || newPermissionPolicy != existing.effectivePermissionPolicy()
                || !newEnabled;
        AcpPeer updated = updateAndReload(existing.toBuilder()
                .peerKey(newKey)
                .name(newName)
                .command(newCommand)
                .args(newArgs)
                .env(newEnv)
                .description(cmd.description() != null ? cmd.description().trim() : existing.getDescription())
                .defaultModel(newDefaultModel)
                .permissionPolicy(newPermissionPolicy)
                .enabled(newEnabled)
                .supportsImage(launchConfigChanged ? null : existing.getSupportsImage())
                .supportsMcpHttp(launchConfigChanged ? null : existing.getSupportsMcpHttp())
                .supportsLoadSession(launchConfigChanged ? null : existing.getSupportsLoadSession())
                .supportsResumeSession(launchConfigChanged ? null : existing.getSupportsResumeSession())
                .supportsForkSession(launchConfigChanged ? null : existing.getSupportsForkSession())
                .build());
        if (launchConfigChanged) {
            lastProbeByKey.remove(oldKey);
            lastProbeByKey.remove(updated.getPeerKey());
        }
        if (!newKey.equals(oldKey)) {
            // peerKey 改名时旧 key 废弃，清理其持久化指针；其他配置变更仅关闭内存子进程、保留远端指针。
            purgeSessionsQuietly(oldKey);
            closeSessionsQuietly(updated.getPeerKey());
        } else if (runtimeConfigChanged) {
            closeSessionsQuietly(updated.getPeerKey());
        }
        syncExternalAgent(oldKey, updated);
        return toView(updated);
    }

    public PeerView toggleEnabled(Long id, boolean enabled) {
        AcpPeer existing = repository.findById(id)
                .orElseThrow(() -> new ClientException("未找到外部 ACP Agent: " + id));
        AcpPeer updated = updateAndReload(existing.toBuilder().enabled(enabled).build());
        if (!enabled) {
            closeSessionsQuietly(updated.getPeerKey());
        }
        syncExternalAgent(updated.getPeerKey(), updated);
        return toView(updated);
    }

    public void delete(Long id) {
        repository.findById(id).ifPresent(peer -> {
            // 先校验团队归属再动会话与节点：拦下时什么都没发生，用户把 Agent 移出团队后可以重试。
            if (externalAgentSyncService != null) {
                externalAgentSyncService.assertNotInTeams(peer.getPeerKey());
            }
            lastProbeByKey.remove(peer.getPeerKey());
            purgeSessionsQuietly(peer.getPeerKey());
            repository.delete(peer);
            removeExternalAgent(peer.getPeerKey());
        });
    }

    /** 外部节点是否声明支持原生 {@code session/fork}。 */
    public boolean supportsForkSession(String rawPeerKey) {
        return declaredCapability(rawPeerKey, ProbeSnapshot::supportsForkSession, AcpPeer::getSupportsForkSession);
    }

    /** 外部节点是否声明支持 HTTP MCP 注入。 */
    public boolean supportsMcpHttp(String rawPeerKey) {
        return declaredCapability(rawPeerKey, ProbeSnapshot::supportsMcpHttp, AcpPeer::getSupportsMcpHttp);
    }

    /**
     * 能力声明的单一判据：最近一次探测成功就以它的结论为准；探测失败/未探测时回落持久化的上次成功声明。
     *
     * <p>探测失败不能当成「声明为不支持」—— 那会把重启后仍可用的节点在一次拉不起子进程之后判成无能力。</p>
     */
    private boolean declaredCapability(String rawPeerKey, Function<ProbeSnapshot, Boolean> fromSnapshot,
                                      Function<AcpPeer, Boolean> fromPeer) {
        String key = AcpPeer.normalizePeerKey(rawPeerKey);
        if (key.isEmpty()) {
            return false;
        }
        ProbeSnapshot snapshot = lastProbeByKey.get(key);
        Boolean declared = snapshot != null && snapshot.status() == ProbeStatus.READY
                ? fromSnapshot.apply(snapshot)
                : null;
        if (declared == null) {
            declared = repository.findByPeerKey(key).map(fromPeer).orElse(null);
        }
        return Boolean.TRUE.equals(declared);
    }

    /** 手动触发一次标准 ACP stdio 握手测试（拉起 → initialize → 探测模型配置 → 立即关闭，并持久化能力声明）。 */
    public PeerView probeNow(Long id) {
        AcpPeer peer = repository.findById(id)
                .orElseThrow(() -> new ClientException("未找到外部 ACP Agent: " + id));
        if (acpClient == null) {
            lastProbeByKey.put(peer.getPeerKey(), new ProbeSnapshot(
                    ProbeStatus.ERROR, Instant.now(), null, null, null, null, List.of(),
                    null, null, null, null, null, "ACP 出站客户端未就绪"));
            return toView(peer);
        }
        AcpClient.ProbeResult result = acpClient.probe(peer);
        ProbeSnapshot snapshot = result.ok()
                ? new ProbeSnapshot(ProbeStatus.READY, Instant.now(),
                        result.protocolVersion(), result.agentName(), result.agentVersion(),
                        result.currentModel(), result.availableModels(), result.supportsImage(),
                        result.supportsMcpHttp(), result.supportsLoadSession(),
                        result.supportsResumeSession(), result.supportsForkSession(), null)
                : new ProbeSnapshot(ProbeStatus.ERROR, Instant.now(),
                        null, null, null, null, List.of(),
                        null, null, null, null, null, result.errorMessage());
        lastProbeByKey.put(peer.getPeerKey(), snapshot);
        if (result.ok()) {
            peer = updateAndReload(peer.toBuilder()
                    .supportsImage(result.supportsImage())
                    .supportsMcpHttp(result.supportsMcpHttp())
                    .supportsLoadSession(result.supportsLoadSession())
                    .supportsResumeSession(result.supportsResumeSession())
                    .supportsForkSession(result.supportsForkSession())
                    .build());
        }
        return toView(peer);
    }

    private void syncExternalAgent(String previousPeerKey, AcpPeer peer) {
        if (externalAgentSyncService != null) {
            externalAgentSyncService.syncPeer(previousPeerKey, peer);
        }
    }

    private void removeExternalAgent(String peerKey) {
        if (externalAgentSyncService != null) {
            externalAgentSyncService.removePeer(peerKey);
        }
    }

    private void closeSessionsQuietly(String peerKey) {
        if (acpClient != null && peerKey != null && !peerKey.isBlank()) {
            acpClient.closePeerSessions(peerKey);
        }
    }

    private void purgeSessionsQuietly(String peerKey) {
        if (acpClient != null && peerKey != null && !peerKey.isBlank()) {
            acpClient.purgePeerSessions(peerKey);
        }
    }

    private AcpPeer insertAndReload(AcpPeer peer) {
        repository.save(peer);
        return repository.findByPeerKey(peer.getPeerKey()).orElse(peer);
    }

    private AcpPeer updateAndReload(AcpPeer peer) {
        repository.updateById(peer);
        return repository.findByPeerKey(peer.getPeerKey()).orElse(peer);
    }

    private PeerView toView(AcpPeer peer) {
        ProbeSnapshot probe = lastProbeByKey.getOrDefault(peer.getPeerKey(), ProbeSnapshot.unknown());
        return new PeerView(
                peer.getId(),
                peer.getPeerKey(),
                peer.getName(),
                peer.getCommand(),
                peer.safeArgs(),
                peer.safeEnv(),
                peer.getDescription(),
                peer.effectiveDefaultModel(),
                peer.effectivePermissionPolicy().name(),
                peer.isEnabled(),
                probe.status(),
                probe.probedAt(),
                probe.protocolVersion(),
                probe.agentName(),
                probe.agentVersion(),
                probe.currentModel(),
                probe.availableModels(),
                probe.supportsImage() != null ? probe.supportsImage() : peer.getSupportsImage(),
                probe.supportsMcpHttp() != null ? probe.supportsMcpHttp() : peer.getSupportsMcpHttp(),
                probe.supportsLoadSession() != null ? probe.supportsLoadSession() : peer.getSupportsLoadSession(),
                probe.supportsResumeSession() != null ? probe.supportsResumeSession() : peer.getSupportsResumeSession(),
                probe.supportsForkSession() != null ? probe.supportsForkSession() : peer.getSupportsForkSession(),
                probe.lastError());
    }

    private static String requireCommand(String raw) {
        String command = raw == null ? "" : raw.trim();
        if (command.isEmpty()) {
            throw new ClientException("启动命令不能为空");
        }
        return command;
    }

    private static String requireName(String name, String peerKey) {
        if (name != null && !name.isBlank()) {
            return name.trim();
        }
        if (peerKey != null && !peerKey.isBlank()) {
            return peerKey.trim();
        }
        throw new ClientException("外部 ACP Agent 名称不能为空");
    }

    private static String resolvePeerKey(String rawKey, String fallbackName) {
        String candidate = rawKey != null && !rawKey.isBlank() ? rawKey : fallbackName;
        String normalized = AcpPeer.normalizePeerKey(candidate);
        if (normalized.isEmpty()) {
            throw new ClientException("无法生成有效的 peerKey，请提供英文标识");
        }
        return normalized;
    }

    private static List<String> normalizeArgs(List<String> rawArgs) {
        if (rawArgs == null || rawArgs.isEmpty()) {
            return List.of();
        }
        return rawArgs.stream()
                .filter(s -> s != null && !s.isBlank())
                .map(String::trim)
                .toList();
    }

    private static Map<String, String> normalizeEnv(Map<String, String> rawEnv) {
        if (rawEnv == null || rawEnv.isEmpty()) {
            return Map.of();
        }
        Map<String, String> result = new LinkedHashMap<>();
        rawEnv.forEach((k, v) -> {
            if (k != null && !k.isBlank() && v != null) {
                result.put(k.trim(), v);
            }
        });
        return result;
    }

    private static String trimToEmpty(String raw) {
        return raw == null ? "" : raw.trim();
    }

    private static String trimToNull(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
