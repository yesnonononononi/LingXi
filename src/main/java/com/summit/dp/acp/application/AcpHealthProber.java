package com.summit.dp.acp.application;

import com.summit.dp.acp.domain.AcpPeer;

/**
 * 外部 ACP Peer 健康探活端口：由 {@code workflow/infrastructure/acp} 的 ACP Client 实现。
 */
@FunctionalInterface
public interface AcpHealthProber {

    /**
     * 探测远端 ACP 节点是否可达。
     *
     * @param peer 已登记的外部节点
     * @return {@code null} 表示探活成功；非空字符串表示失败原因
     */
    String probe(AcpPeer peer);
}
