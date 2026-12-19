package com.summit.dp.acp.infrastructure;

import com.summit.ddd.infrastructure.repository.json.AbstractJsonRepository;
import com.summit.dp.acp.domain.AcpPeer;
import com.summit.dp.acp.domain.AcpPeerRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Repository;

import java.nio.file.Path;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * 外部 ACP Peer 仓储：持久化到 JSON 配置文件（{@code acp-peers.json}），与 {@code agents.json} 同构。
 */
@Repository
public class JsonAcpPeerRepository extends AbstractJsonRepository<AcpPeer, AcpPeerPO>
        implements AcpPeerRepository {

    public JsonAcpPeerRepository(
            @Value("${lingxi.config.acp-peers.path:${user.home}/.lingxi/config/acp-peers.json}") String path) {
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
    public Optional<AcpPeer> findPeerById(Long id) {
        if (id == null) {
            return Optional.empty();
        }
        return super.findById(id);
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
    public Optional<AcpPeer> findByBaseUrl(String baseUrl) {
        String normalized = AcpPeer.normalizeBaseUrl(baseUrl);
        if (normalized.isEmpty()) {
            return Optional.empty();
        }
        return store.access(false, records -> records.stream()
                .filter(po -> normalized.equalsIgnoreCase(AcpPeer.normalizeBaseUrl(po.getBaseUrl())))
                .findFirst()
                .map(this::toModel));
    }

    @Override
    public AcpPeer savePeer(AcpPeer peer) {
        Number id = super.save(peer, AcpPeerPO::getId);
        return id == null ? peer : findPeerById(id.longValue()).orElse(peer);
    }

    @Override
    public boolean deletePeerById(Long id) {
        if (id == null) {
            return false;
        }
        return Boolean.TRUE.equals(store.access(true, records -> records.removeIf(po -> id.equals(po.getId()))));
    }

    @Override
    protected AcpPeer toModel(AcpPeerPO po) {
        return AcpPeer.builder()
                .id(po.getId())
                .peerKey(po.getPeerKey())
                .name(po.getName())
                .baseUrl(po.getBaseUrl())
                .description(po.getDescription())
                .authToken(po.getAuthToken())
                .enabled(po.getEnabled())
                .source(po.getSource())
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
                .baseUrl(model.getBaseUrl())
                .description(model.getDescription())
                .authToken(model.getAuthToken())
                .enabled(model.getEnabled())
                .source(model.getSource())
                .createTime(model.getCreateTime())
                .updateTime(model.getUpdateTime())
                .build();
    }
}
