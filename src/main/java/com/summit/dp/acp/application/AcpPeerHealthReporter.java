package com.summit.dp.acp.application;

/**
 * 外部 ACP Peer 健康状态回报端口：出站客户端在 SSE 心跳、调用成功或失败时上报，
 * 与登记册的健康存储解耦，避免基础设施层反向依赖应用服务。
 */
public interface AcpPeerHealthReporter {

    /** 远端可达（探活成功、SSE 建流或收到事件）。 */
    void markAlive(String peerKey);

    /** 远端不可达或调用失败，推进退避。 */
    void markFailure(String peerKey, String reason);

    /** 活跃事件流开始：存续期间跳过空闲探活。 */
    void onStreamOpened(String peerKey);

    /** 活跃事件流结束：释放计数。 */
    void onStreamClosed(String peerKey);
}
