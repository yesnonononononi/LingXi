package com.summit.dp.shared.model;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 思考深度/推理等级；空值表示沿用模型/框架缺省。
 *
 * <p>全局设置（{@code user_configs.reasoning_effort}）与单条模型配置
 * （{@code models.json} 的 {@code reasoningEffort}）共用这一份取值白名单，
 * 因此落在共享包而不是任一侧的领域包。</p>
 */
@AllArgsConstructor
@Getter
public enum ReasoningEffort {
    LOW("low"),
    OFF("off"),
    MEDIUM("medium"),
    HIGH("high"),
    XHIGH("xhigh"),
    MAX("max");

    private final String value;

    public static ReasoningEffort fromValue(String value) {
        for (ReasoningEffort reasoningEffort : values()) {
            if (reasoningEffort.value.equals(value)) return reasoningEffort;
        }
        return null;
    }
}
