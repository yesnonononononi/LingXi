package com.summit.dp.acp.domain;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * 外部 ACP Agent 登记项：描述一个可被 LingXi 出站委派的外部 Agent 节点。
 */
@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
public class AcpPeer {

    public static final String SOURCE_MANUAL = "MANUAL";
    public static final String SOURCE_SELF_REGISTERED = "SELF_REGISTERED";

    private Long id;
    /** 稳定唯一标识（供模型委派时传 peerKey，如 claude-code / codex）。 */
    private String peerKey;
    private String name;
    /** 远端 ACP 服务基址（不含末尾斜杠）。 */
    private String baseUrl;
    private String description;
    private String authToken;
    @Builder.Default
    private Boolean enabled = Boolean.TRUE;
    @Builder.Default
    private String source = SOURCE_MANUAL;
    private Instant createTime;
    private Instant updateTime;

    public boolean isEnabled() {
        return !Boolean.FALSE.equals(enabled);
    }

    public static String normalizeBaseUrl(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    public static String normalizePeerKey(String raw) {
        if (raw == null) {
            return "";
        }
        return raw.trim().toLowerCase().replaceAll("[^a-z0-9._-]+", "-");
    }
}
