package com.summit.lx.acp.domain;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 外部标准 ACP Agent 登记项：描述一个通过标准 ACP（JSON-RPC over stdio）拉起的外部编码 Agent。
 */
@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
public class AcpPeer {

    /**
     * 外部 Agent 发起 {@code session/request_permission} 时的处理策略。
     */
    public enum PermissionPolicy {
        /** 桥接到 LingXi 主会话审批卡片，等待人工批准或拒绝（默认）。 */
        ASK_USER,
        /** 自动选择允许（优先 allow_once），适合已信任的自动化委派。 */
        AUTO_APPROVE,
        /** 一律自动拒绝，仅允许只读或无需审批的操作。 */
        REJECT_ALL;

        public static PermissionPolicy fromString(String raw) {
            if (raw == null || raw.isBlank()) {
                return ASK_USER;
            }
            try {
                return PermissionPolicy.valueOf(raw.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                return ASK_USER;
            }
        }
    }

    private Long id;
    /** 稳定唯一标识（供模型委派时传 peerKey，如 gemini / antigravity / claude-code / codex）。 */
    private String peerKey;
    private String name;
    /** 启动标准 ACP 子进程的可执行命令（如 gemini / agy / npx）。 */
    private String command;
    /** 命令行参数（如 ["--experimental-acp"] / ["acp"] / ["-y", "@agentclientprotocol/codex-acp"]）。 */
    @Builder.Default
    private List<String> args = List.of();
    /** 附加环境变量（可选，在继承当前环境基础上叠加）。 */
    @Builder.Default
    private Map<String, String> env = Map.of();
    private String description;
    /** 可选默认模型 ID（对应 ACP session/set_config_option 的 model 项；留空沿用外部 Agent 默认模型）。 */
    private String defaultModel;
    @Builder.Default
    private PermissionPolicy permissionPolicy = PermissionPolicy.ASK_USER;
    @Builder.Default
    private boolean enabled = true;
    /** 最近一次握手探测持久化的图片输入能力声明（避免重启后能力丢失）。 */
    private Boolean supportsImage;
    /** 最近一次握手探测持久化的 HTTP MCP 注入能力声明（外部指挥者准入真源，重启后不失效）。 */
    private Boolean supportsMcpHttp;
    /** 最近一次握手探测持久化的 {@code session/load} 能力声明。 */
    private Boolean supportsLoadSession;
    /** 最近一次握手探测持久化的 {@code session/resume} 能力声明。 */
    private Boolean supportsResumeSession;
    /** 最近一次握手探测持久化的 {@code session/fork} 能力声明。 */
    private Boolean supportsForkSession;
    private Instant createTime;
    private Instant updateTime;

    public PermissionPolicy effectivePermissionPolicy() {
        return permissionPolicy == null ? PermissionPolicy.ASK_USER : permissionPolicy;
    }

    public String effectiveDefaultModel() {
        if (defaultModel == null) {
            return null;
        }
        String trimmed = defaultModel.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    public List<String> safeArgs() {
        return args == null ? List.of() : args;
    }

    public Map<String, String> safeEnv() {
        return env == null ? Map.of() : env;
    }

    public static String normalizePeerKey(String raw) {
        if (raw == null) {
            return "";
        }
        return raw.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9._-]+", "-");
    }
}
