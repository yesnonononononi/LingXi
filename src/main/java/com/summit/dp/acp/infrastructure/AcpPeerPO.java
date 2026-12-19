package com.summit.dp.acp.infrastructure;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * 外部 ACP Peer 的 JSON 配置持久化对象（{@code acp-peers.json}）。
 */
@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
public class AcpPeerPO {

    private Long id;
    private String peerKey;
    private String name;
    private String baseUrl;
    private String description;
    private String authToken;
    private Boolean enabled;
    private String source;
    private Instant createTime;
    private Instant updateTime;
}
