package com.summit.dp.acp.domain;

import java.util.List;
import java.util.Optional;

/**
 * 外部 ACP Peer 登记册仓储端口。
 */
public interface AcpPeerRepository {

    List<AcpPeer> findAll();

    Optional<AcpPeer> findPeerById(Long id);

    Optional<AcpPeer> findByPeerKey(String peerKey);

    Optional<AcpPeer> findByBaseUrl(String baseUrl);

    AcpPeer savePeer(AcpPeer peer);

    boolean deletePeerById(Long id);
}
