package com.summit.lx.acp.infrastructure;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 外部标准 ACP Agent 的 JSON 配置持久化对象（{@code acp-peers.json}）。
 *
 * <p>显式忽略未知字段，保证升级后读取旧版含 {@code baseUrl/authToken/source} 的配置文件时不报错。</p>
 */
@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class AcpPeerPO {

    private Long id;
    private String peerKey;
    private String name;
    private String command;
    private List<String> args;
    private Map<String, String> env;
    private String description;
    private String defaultModel;
    private String permissionPolicy;
    private Boolean enabled;
    private Boolean supportsImage;
    private Boolean supportsMcpHttp;
    private Boolean supportsLoadSession;
    private Boolean supportsResumeSession;
    private Boolean supportsForkSession;
    private Instant createTime;
    private Instant updateTime;
}
