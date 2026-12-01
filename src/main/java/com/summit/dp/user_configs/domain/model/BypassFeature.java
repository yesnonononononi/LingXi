package com.summit.dp.user_configs.domain.model;

/**
 * 旁路功能清单：主对话之外的短文本调用，统一由旁路模型执行。
 *
 * <p><b>开关与「用哪个模型」彻底解耦</b>：模型由 {@link UserConfig#getBypassModelId()} 统一指定，
 * 每个功能只留一个布尔开关。开关开着但模型没配时该功能静默跳过，不回落对话模型，
 * 避免旁路任务占用对话模型的调用预算。</p>
 */
public enum BypassFeature {

    /** 上下文压缩：上下文用量达到阈值时，由旁路模型生成历史摘要。 */
    COMPACTION,

    /** 指令预测：每轮结束后，由旁路模型生成下一轮的输入建议。 */
    PREDICTION,

    /** 会话命名：首条消息发出后，由旁路模型生成会话标题。 */
    SESSION_NAMING,

    /** 执行收口后自动沉淀记忆：由旁路模型提取事实写入工作记忆与长期记忆。 */
    MEMORY_DISTILL
}
