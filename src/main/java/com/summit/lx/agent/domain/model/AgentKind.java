package com.summit.lx.agent.domain.model;

import java.util.Locale;

/**
 * 智能体来源分类。
 *
 * <p>作为上游结构性区分的唯一枚举口径：
 * <ul>
 *   <li>{@link #SYSTEM}：随包播种的系统内置智能体（如默认智能体、浏览器操控）；</li>
 *   <li>{@link #EXTERNAL}：通过标准 ACP 接入的外部智能体，执行期按 {@code isExternal()} 路由到外部执行器；</li>
 *   <li>{@link #CUSTOM}：用户在本地创建的自定义智能体。</li>
 * </ul>
 * </p>
 */
public enum AgentKind {
    SYSTEM,
    EXTERNAL,
    CUSTOM;

    /**
     * 兼容历史持久化记录的归一解析：旧 {@code agents.json} 未写入 {@code kind} 时，
     * 按是否带 {@code builtinKey} 自动归入 {@link #SYSTEM} 或 {@link #CUSTOM}。
     */
    public static AgentKind fromRecord(String raw, String builtinKey, String externalPeerKey) {
        if (raw != null && !raw.isBlank()) {
            try {
                return AgentKind.valueOf(raw.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
                // 无法识别的旧值按结构字段兜底
            }
        }
        if (externalPeerKey != null && !externalPeerKey.isBlank()) {
            return EXTERNAL;
        }
        if (builtinKey != null && !builtinKey.isBlank()) {
            return SYSTEM;
        }
        return CUSTOM;
    }
}
