package com.summit.dp.user_configs.infrastructure.fs;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/**
 * 旧版全局默认 Agent（{@code settings.json} 里的 {@code agentId}）的只读入口。
 *
 * <p><b>为什么用 JsonNode 树读</b>：这个键已经不在 {@code UserConfigPO} 的模型里了，
 * 走仓储读只能看到「被忽略后的结果」，而迁移要的恰恰是「文件里还有没有这个键」这个事实 ——
 * 它同时充当迁移的幂等判据（键还在 = 没迁完，下次启动重试）。</p>
 *
 * <p>本类只是读：删键由 {@code UserConfigRepository} 重写设置文件完成（PO 已无该字段，写回即消费），
 * 绝不在这里手工改 JSON 文本。</p>
 *
 * <p>审批档位（{@code permissionMode}）不在本类里：它是全局设置的一等字段，由
 * {@code UserConfigRepository} 直接读写，无需任何迁移。</p>
 */
@Component
public class SettingsLegacyAgentDefault {

    /** 旧版全局默认 Agent 的键名。 */
    private static final String AGENT_ID_KEY = "agentId";

    private final Path settingsFile;
    private final ObjectMapper objectMapper;

    public SettingsLegacyAgentDefault(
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
     * 读取旧版全局默认 Agent。
     *
     * <p>返回空表示文件里已经<b>不再出现</b>这个键 —— 迁移已完成，调用方无需再查库。
     * 值为 {@code null} 的键也算「还在」：它同样需要被重写掉，否则每次启动都会再试一遍。</p>
     *
     * @return 旧值快照；键不在时为空
     * @throws IllegalStateException 设置文件存在但读不出来（内容不是合法 JSON 或取值不合法）
     */
    public Optional<LegacyAgentDefault> read() {
        if (!Files.exists(settingsFile)) {
            return Optional.empty();
        }
        JsonNode record = settingsRecord();
        if (record == null || !record.has(AGENT_ID_KEY)) {
            return Optional.empty();
        }
        return Optional.of(new LegacyAgentDefault(readId(record.get(AGENT_ID_KEY))));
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
     * 迁移前的全局默认 Agent 快照。
     *
     * @param agentId 旧全局默认 Agent id；null = 未选过（存量会话保持「无 Agent」）
     */
    public record LegacyAgentDefault(Long agentId) {
    }
}
