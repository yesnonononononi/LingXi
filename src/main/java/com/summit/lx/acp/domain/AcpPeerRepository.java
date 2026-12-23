package com.summit.lx.acp.domain;

import com.summit.ddd.domain.repository.RepositoryTemplate;

import java.util.List;
import java.util.Optional;

/**
 * 外部标准 ACP Agent 登记册仓储端口。
 */
public interface AcpPeerRepository extends RepositoryTemplate<AcpPeer, Long> {

    List<AcpPeer> findAll();

    Optional<AcpPeer> findByPeerKey(String peerKey);
}
