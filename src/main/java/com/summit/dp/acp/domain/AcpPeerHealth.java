package com.summit.dp.acp.domain;

import java.time.Instant;

/**
 * 外部 ACP Peer 运行期健康快照（纯内存态，不写配置文件避免探活刷盘）。
 */
public record AcpPeerHealth(
        Status status,
        Instant lastSeenAt,
        int consecutiveFailures,
        Instant nextProbeAt,
        String lastError
) {

    public enum Status {
        ONLINE,
        DEGRADED,
        OFFLINE,
        UNKNOWN
    }

    public static AcpPeerHealth unknown() {
        return new AcpPeerHealth(Status.UNKNOWN, null, 0, null, null);
    }

    public static AcpPeerHealth online(Instant now, Instant nextProbeAt) {
        return new AcpPeerHealth(Status.ONLINE, now, 0, nextProbeAt, null);
    }

    public boolean isOnline() {
        return status == Status.ONLINE;
    }
}
