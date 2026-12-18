package com.summit.dp.user_configs.infrastructure.fs;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/**
 * 旧版全局执行默认值（{@code settings.json} 里的 {@code agentId} / {@code permissionMode}）的只读入口。
 *
 * <p><b>为什么用 JsonNode 树读</b>：这两个键已经不在 {@code UserConfigPO} 的模型里了，
 * 走仓储读只能看到「被忽略后的结果」，而迁移要的恰恰是「文件里还有没有这两个键」这个事实
 * —— 它同时充当迁移的幂等判据（键还在 = 没迁完，下次启动重试）。</p>
 *
 * <p>本类只是读：删键由 {@code UserConfigRepository} 重写设置文件完成（PO 已无这两字段，
 * 写回即消费），绝不在这里手工改 JSON 文本。</p>
 */
@Component
public class SettingsLegacyExecutionDefaults {

    /** 旧版全局默认 Agent 的键名。 */
    private static final String AGENT_ID_KEY = "agentId";
    /** 旧版全局默认权限档位的键名。 */
    private static final String PERMISSION_MODE_KEY = "permissionMode";
    /** 更早的双字段口径：工作区访问边界与命令审批策略（档位缺值时按它们推导）。 */
    private static final String LEGACY_ACCESS_MODE_KEY = "accessMode";
    private static final String LEGACY_COMMAND_POLICY_KEY = "commandApprovalPolicy";

    private final Path settingsFile;
    private final ObjectMapper objectMapper;

    public SettingsLegacyExecutionDefaults(
            @Value("${lingxi.config.settings.path:${user.home}/.lingxi/config/settings.json}") String settingsPath,
            ObjectMapper objectMapper) {
        if (settingsPath == null || settingsPath.isBlank()) {
            throw new IllegalArgumentException("设置文件路径不能为空");
        }
        if (objectMapper == null) {
            throw new IllegalArgumentException("JSON 解析器不能为空");
        }
        this.settingsFile = Path.of(settingsPath);
        this.objectMapper = objectMapper;
    }

    /**
     * 读取旧版全局执行默认值。
     *
     * <p>返回空表示文件里已经<b>不再出现</b>这两个键 —— 迁移已完成，调用方无需再查库。
     * 值为 {@code null} 的键也算「还在」：它同样需要被重写掉，否则每次启动都会再试一遍。</p>
     *
     * <p>档位取值规则：键在就按它解析；缺值（键不在或为 null）时按旧双字段
     * {@code fromLegacy(accessMode, commandApprovalPolicy)} 推导，两者皆无即默认档。
     * 推出来的档位若是会话不可选档（如历史 {@code READ_ONLY_REVIEW}）一律归一为默认档
     * —— 不可选档位落到会话列上会让设置页出现一个选不出来的值。</p>
     *
     * @return 旧值快照；两键都不在时为空
     * @throws IllegalStateException 设置文件存在但读不出来（内容不是合法 JSON 或取值不合法）
     */
    public Optional<LegacyExecutionDefaults> read() {
        if (!Files.exists(settingsFile)) {
            return Optional.empty();
        }
        JsonNode record = settingsRecord();
        if (record == null) {
            return Optional.empty();
        }
        if (!record.has(AGENT_ID_KEY) && !record.has(PERMISSION_MODE_KEY)) {
            return Optional.empty();
        }
        Long agentId = readId(record.get(AGENT_ID_KEY));
        String rawMode = textOf(record.get(PERMISSION_MODE_KEY));
        AgentPermissionMode mode = rawMode == null
                ? AgentPermissionMode.fromLegacy(textOf(record.get(LEGACY_ACCESS_MODE_KEY)),
                textOf(record.get(LEGACY_COMMAND_POLICY_KEY)))
                : AgentPermissionMode.parse(rawMode);
        return Optional.of(new LegacyExecutionDefaults(agentId, AgentPermissionMode.selectableOrDefault(mode)));
    }

    /**
     * 取设置文件里那一条配置记录。
     *
     * <p>设置文件是一个 JSON 数组（仓储按「记录列表」序列化，单例固定一行），
     * 也兼容纯对象形态：两种形态取到的都是同一条记录。</p>
     */
    private JsonNode settingsRecord() {
        String raw;
        try {
            raw = Files.readString(settingsFile);
        } catch (IOException failure) {
            throw new IllegalStateException("读取设置文件失败: " + settingsFile, failure);
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(raw);
        } catch (IOException failure) {
            throw new IllegalStateException("设置文件不是合法 JSON: " + settingsFile, failure);
        }
        if (root == null || root.isNull() || root.isMissingNode()) {
            return null;
        }
        if (root.isArray()) {
            return root.isEmpty() ? null : root.get(0);
        }
        return root;
    }

    /** 读取标识类取值：键缺失/null/空串一律 null；写成数字或字符串都认。 */
    private static Long readId(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isNumber()) {
            return node.longValue();
        }
        String text = textOf(node);
        if (text == null) {
            return null;
        }
        try {
            return Long.valueOf(text);
        } catch (NumberFormatException invalid) {
            throw new IllegalStateException("设置文件里的 " + AGENT_ID_KEY + " 不是合法标识: " + text);
        }
    }

    /** 取文本取值：缺失/null/空白一律 null。 */
    private static String textOf(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        String text = node.asText();
        return text == null || text.isBlank() ? null : text.trim();
    }

    /**
     * 迁移前的全局执行默认值快照。
     *
     * @param agentId        旧全局默认 Agent id；null = 未选过（存量会话保持「无 Agent」）
     * @param permissionMode 旧全局默认权限档位；已归一为会话可选档位，不为空
     */
    public record LegacyExecutionDefaults(Long agentId, AgentPermissionMode permissionMode) {
    }
}
