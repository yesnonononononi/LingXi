package com.summit.lx.agent.domain.model;

import java.util.Locale;

/**
 * 智能体来源分类。
 *
 * <p>作为上游结构性区分的唯一枚举口径：
 * <ul>
 *   <li>{@link #SYSTEM}：随包播种的系统内置智能体（如默认智能体、浏览器操控）；</li>
 *   <li>{@link #EXTERNAL}：通过标准 ACP 接入的外部智能体，执行期按分类经运行时策略路由器分发到外部策略实现；</li>
 *   <li>{@link #CUSTOM}：用户在本地创建的自定义智能体。</li>
 * </ul>
 * </p>
 */
public enum AgentKind {
    SYSTEM,
    EXTERNAL,
    CUSTOM;

    /** 解析分类枚举值；为空时缺省为 {@link #CUSTOM}（用于视图对象等非持久化入口）。 */
    public static AgentKind of(String raw) {
        return raw == null || raw.isBlank() ? CUSTOM : parseName(raw);
    }

    /** 严格解析持久化的分类枚举值：缺失或非法取值一律失败，不做旧数据隐式回落。 */
    public static AgentKind parseRequired(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalStateException("智能体记录缺少 kind 字段");
        }
        try {
            return parseName(raw);
        } catch (IllegalArgumentException invalid) {
            throw new IllegalStateException("智能体记录 kind 取值非法: " + raw, invalid);
        }
    }

    private static AgentKind parseName(String raw) {
        return AgentKind.valueOf(raw.trim().toUpperCase(Locale.ROOT));
    }

    /**
     * 校验智能体分类与结构主键的一致性，禁止 {@code kind} 与 {@code builtinKey}/{@code externalPeerKey}
     * 出现矛盾态：
     * <ul>
     *   <li>{@link #SYSTEM} 必须且仅能携带 {@code builtinKey}；</li>
     *   <li>{@link #EXTERNAL} 必须且仅能携带 {@code externalPeerKey}；</li>
     *   <li>{@link #CUSTOM} 不得携带任何系统或外部主键。</li>
     * </ul>
     */
    public static AgentKind requireConsistent(AgentKind kind, String builtinKey, String externalPeerKey) {
        AgentKind resolved = kind == null ? CUSTOM : kind;
        boolean hasBuiltin = builtinKey != null && !builtinKey.isBlank();
        boolean hasExternal = externalPeerKey != null && !externalPeerKey.isBlank();
        if (hasBuiltin && hasExternal) {
            throw new IllegalStateException("智能体不能同时声明 builtinKey 与 externalPeerKey");
        }
        switch (resolved) {
            case SYSTEM -> {
                if (!hasBuiltin) {
                    throw new IllegalStateException("SYSTEM 智能体缺少 builtinKey");
                }
            }
            case EXTERNAL -> {
                if (!hasExternal) {
                    throw new IllegalStateException("EXTERNAL 智能体缺少 externalPeerKey");
                }
            }
            case CUSTOM -> {
                if (hasBuiltin) {
                    throw new IllegalStateException(
                            "带有 builtinKey(" + builtinKey + ") 的智能体分类不能为 CUSTOM，必须为 SYSTEM");
                }
                if (hasExternal) {
                    throw new IllegalStateException(
                            "带有 externalPeerKey(" + externalPeerKey + ") 的智能体分类不能为 CUSTOM，必须为 EXTERNAL");
                }
            }
        }
        return resolved;
    }
}
