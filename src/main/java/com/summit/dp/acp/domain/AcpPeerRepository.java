package com.summit.dp.acp.domain;

import com.summit.ddd.domain.repository.RepositoryTemplate;

import java.util.List;
import java.util.Optional;

/**
 * 外部 ACP Peer 登记册仓储端口：沿用 {@link RepositoryTemplate} 的标准 CRUD 语义，
 * 只补充按业务键（peerKey / baseUrl）查询与全量列出。
 */
public interface AcpPeerRepository extends RepositoryTemplate<AcpPeer, Long> {

    List<AcpPeer> findAll();

    Optional<AcpPeer> findByPeerKey(String peerKey);

    Optional<AcpPeer> findByBaseUrl(String baseUrl);
}
