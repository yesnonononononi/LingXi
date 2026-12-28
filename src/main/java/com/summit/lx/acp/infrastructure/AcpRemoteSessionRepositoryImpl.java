package com.summit.lx.acp.infrastructure;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.summit.lx.acp.domain.AcpRemoteSession;
import com.summit.lx.acp.domain.AcpRemoteSessionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Optional;

/** 基于 MyBatis-Plus 的远端会话绑定仓储：一个 (会话, 节点) 至多一行。 */
@Repository
@RequiredArgsConstructor
public class AcpRemoteSessionRepositoryImpl implements AcpRemoteSessionRepository {

    private final AcpRemoteSessionMapper mapper;

    @Override
    public Optional<AcpRemoteSession> find(long ownerSessionId, String peerKey) {
        AcpRemoteSessionPO po = mapper.selectOne(new LambdaQueryWrapper<AcpRemoteSessionPO>()
                .eq(AcpRemoteSessionPO::getOwnerSessionId, ownerSessionId)
                .eq(AcpRemoteSessionPO::getPeerKey, peerKey));
        return Optional.ofNullable(po)
                .map(row -> new AcpRemoteSession(row.getOwnerSessionId(), row.getPeerKey(),
                        row.getRemoteSessionId(), row.getCwd()));
    }

    @Override
    public void save(AcpRemoteSession session) {
        AcpRemoteSessionPO existing = mapper.selectOne(new LambdaQueryWrapper<AcpRemoteSessionPO>()
                .eq(AcpRemoteSessionPO::getOwnerSessionId, session.ownerSessionId())
                .eq(AcpRemoteSessionPO::getPeerKey, session.peerKey()));
        AcpRemoteSessionPO row = existing == null ? new AcpRemoteSessionPO() : existing;
        row.setOwnerSessionId(session.ownerSessionId());
        row.setPeerKey(session.peerKey());
        row.setRemoteSessionId(session.remoteSessionId());
        row.setCwd(session.cwd());
        row.setUpdatedAt(LocalDateTime.now());
        if (existing == null) {
            mapper.insert(row);
        } else {
            mapper.updateById(row);
        }
    }

    @Override
    public void delete(long ownerSessionId, String peerKey) {
        mapper.delete(new LambdaQueryWrapper<AcpRemoteSessionPO>()
                .eq(AcpRemoteSessionPO::getOwnerSessionId, ownerSessionId)
                .eq(AcpRemoteSessionPO::getPeerKey, peerKey));
    }

    @Override
    public void deleteByPeerKey(String peerKey) {
        mapper.delete(new LambdaQueryWrapper<AcpRemoteSessionPO>()
                .eq(AcpRemoteSessionPO::getPeerKey, peerKey));
    }

    @Override
    public void deleteByOwnerSessionIds(Collection<Long> ownerSessionIds) {
        if (ownerSessionIds == null || ownerSessionIds.isEmpty()) {
            return;
        }
        mapper.delete(new LambdaQueryWrapper<AcpRemoteSessionPO>()
                .in(AcpRemoteSessionPO::getOwnerSessionId, ownerSessionIds));
    }
}
