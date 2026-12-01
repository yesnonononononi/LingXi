package com.summit.dp.user_configs.domain.model;

/**
 * 旁路功能清单：主对话之外、为了不动用主力预算而单独用廉价模型执行的功能。
 *
 * <p><b>开关与「用哪个模型」彻底解耦</b>：模型由 {@link UserConfig#getBypassModelId()} 统一指定，
 * 每个功能只留一个布尔开关。开关开着但模型没配时该功能静默跳过，绝不回落主力对话模型 ——
 * 回落会让「廉价旁路」变成「悄悄烧贵模型」。</p>
 */
public enum BypassFeature {

    /** 上下文压缩：用量达到阈值时用旁路模型生成摘要。 */
    COMPACTION,

    /** 指令预测：轮末猜用户下一句会说什么。 */
    PREDICTION,

    /** 会话命名：首条消息后把标题换成模型概括。 */
    SESSION_NAMING,

    /** 执行收口后自动沉淀记忆（工作记忆与用户长期记忆）。 */
    MEMORY_DISTILL
}
