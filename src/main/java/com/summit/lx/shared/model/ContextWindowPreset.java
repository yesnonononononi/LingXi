package com.summit.lx.shared.model;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 单次模型请求的上下文窗口档位。
 *
 * <p>设置页选择框（{@code settings.json} 的 {@code contextWindow}）与框架请求窗口
 * {@code ContextSpec.contextWindow.inputTokens} 共用这一份换算，因此落在共享包而不是任一侧的领域包：
 * 档位字面量与前端选择框一致（{@code 256k/300k/512k/1m}），token 数按 1024 进制换算，
 * 与框架默认窗口（256K = 262144）同口径。空值表示未设置，读取时归一到 {@link #K256}。</p>
 */
@AllArgsConstructor
@Getter
public enum ContextWindowPreset {
    K256("256k", 256 * 1024),
    K300("300k", 300 * 1024),
    K512("512k", 512 * 1024),
    M1("1m", 1024 * 1024);

    private final String value;
    private final int tokens;

    public static ContextWindowPreset fromValue(String value) {
        for (ContextWindowPreset preset : values()) {
            if (preset.value.equals(value)) return preset;
        }
        return null;
    }
}
