package com.summit.lx.acp.infrastructure;

import com.summit.ddd.infrastructure.repository.json.AbstractJsonRepository;
import com.summit.lx.acp.domain.AcpPeer;
import com.summit.lx.acp.domain.AcpPeerRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Repository;

import java.nio.file.Path;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 外部标准 ACP Agent 仓储：持久化到 JSON 配置文件（{@code acp-peers.json}），与 {@code agents.json} 同构。
 */
@Repository
public class JsonAcpPeerRepository extends AbstractJsonRepository<AcpPeer, AcpPeerPO>
        implements AcpPeerRepository {

    public JsonAcpPeerRepository(
            @Value("${lingxi.config.acp-peers.path:${lingxi.home}/config/acp-peers.json}") String path) {
        super(Path.of(path), AcpPeerPO.class);
    }

    @Override
    protected Long resolveId(AcpPeerPO po) {
        return po.getId();
    }

    @Override
    protected AcpPeerPO prepareInsert(AcpPeerPO po, long id) {
        Instant now = Instant.now();
        return po.toBuilder()
                .id(id)
                .createTime(po.getCreateTime() == null ? now : po.getCreateTime())
                .updateTime(now)
                .build();
    }

    @Override
    protected AcpPeerPO prepareUpdate(AcpPeerPO previous, AcpPeerPO replacement) {
        return replacement.toBuilder()
                .createTime(previous.getCreateTime())
                .updateTime(Instant.now())
                .build();
    }

    @Override
    public List<AcpPeer> findAll() {
        return store.access(false, records -> records.stream()
                .sorted(Comparator.comparing(AcpPeerPO::getId))
                .map(this::toModel)
                .toList());
    }

    @Override
    public Optional<AcpPeer> findByPeerKey(String peerKey) {
        String normalized = AcpPeer.normalizePeerKey(peerKey);
        if (normalized.isEmpty()) {
            return Optional.empty();
        }
        return store.access(false, records -> records.stream()
                .filter(po -> normalized.equals(AcpPeer.normalizePeerKey(po.getPeerKey())))
                .findFirst()
                .map(this::toModel));
    }

    @Override
    protected AcpPeer toModel(AcpPeerPO po) {
        return AcpPeer.builder()
                .id(po.getId())
                .peerKey(po.getPeerKey())
                .name(po.getName())
                .command(po.getCommand())
                .args(po.getArgs() == null ? List.of() : List.copyOf(po.getArgs()))
                .env(po.getEnv() == null ? Map.of() : Map.copyOf(po.getEnv()))
                .description(po.getDescription())
                .defaultModel(po.getDefaultModel())
                .permissionPolicy(AcpPeer.PermissionPolicy.fromString(po.getPermissionPolicy()))
                .enabled(po.getEnabled() == null || po.getEnabled())
                .supportsImage(po.getSupportsImage())
                .supportsMcpHttp(po.getSupportsMcpHttp())
                .supportsLoadSession(po.getSupportsLoadSession())
                .supportsResumeSession(po.getSupportsResumeSession())
                .supportsForkSession(po.getSupportsForkSession())
                .createTime(po.getCreateTime())
                .updateTime(po.getUpdateTime())
                .build();
    }

    @Override
    protected AcpPeerPO toPO(AcpPeer model) {
        return AcpPeerPO.builder()
                .id(model.getId())
                .peerKey(model.getPeerKey())
                .name(model.getName())
                .command(model.getCommand())
                .args(model.safeArgs().isEmpty() ? List.of() : List.copyOf(model.safeArgs()))
                .env(model.safeEnv().isEmpty() ? Map.of() : new LinkedHashMap<>(model.safeEnv()))
                .description(model.getDescription())
                .defaultModel(model.effectiveDefaultModel())
                .permissionPolicy(model.effectivePermissionPolicy().name())
                .enabled(model.isEnabled())
                .supportsImage(model.getSupportsImage())
                .supportsMcpHttp(model.getSupportsMcpHttp())
                .supportsLoadSession(model.getSupportsLoadSession())
                .supportsResumeSession(model.getSupportsResumeSession())
                .supportsForkSession(model.getSupportsForkSession())
                .createTime(model.getCreateTime())
                .updateTime(model.getUpdateTime())
                .build();
    }
}
