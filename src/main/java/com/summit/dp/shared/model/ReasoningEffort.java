package com.summit.dp.shared.model;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 思考深度/推理等级；空值表示沿用模型/框架缺省。
 *
 * <p>全局设置（{@code settings.json} 的 {@code reasoningEffort}）与 Agent 上声明的档位共用
 * 这一份取值白名单，因此落在共享包而不是任一侧的领域包。模型行不自带档位：档位只有
 * 「Agent 声明的（更具体）+ 全局设置（兜底）」两级来源。</p>
 */
@AllArgsConstructor
@Getter
public enum ReasoningEffort {
    LOW("low"),
    NONE("none"),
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
