package com.summit.lx.user_configs.application.vo;

import com.summit.lx.user_configs.domain.model.BypassFeature;

/**
 * 旁路配置投影：一个旁路模型、它的思考强度、每个功能一个开关。
 *
 * <p>{@link #active} 是运行时的<b>唯一判据</b>：开关开着但旁路模型没配，等于没开。
 * 各调用点不许再各自拼「模型 id 非空 && 开关为真」的两段判断 —— 那正是收敛前
 * 四份配置、四种降级行为各写一遍的来源。</p>
 *
 * @param modelId      旁路模型（关联 model_config.id）；{@code null} 表示未配置
 * @param reasoningEffort 旁路调用的思考强度（预设或自定义强度）；{@code null} 表示沿用全局
 * @param compaction   上下文压缩开关
 * @param prediction   指令预测开关
 * @param sessionNaming 会话命名开关
 * @param memoryDistill 执行收口后自动沉淀记忆开关
 */
public record BypassSettings(
        Long modelId,
        String reasoningEffort,
        boolean compaction,
        boolean prediction,
        boolean sessionNaming,
        boolean memoryDistill
) {

    /** 未配置模型且全部关闭的投影：设置行不存在时使用。 */
    public static BypassSettings disabled() {
        return new BypassSettings(null, null, false, false, false, false);
    }

    /** 开关自身的状态，不关心模型是否配置；仅用于设置页回显。 */
    public boolean enabled(BypassFeature feature) {
        if (feature == null) {
            return false;
        }
        return switch (feature) {
            case COMPACTION -> compaction;
            case PREDICTION -> prediction;
            case SESSION_NAMING -> sessionNaming;
            case MEMORY_DISTILL -> memoryDistill;
        };
    }

    /** 该功能此刻会不会真的发起调用：开关开着，且旁路模型已配置。 */
    public boolean active(BypassFeature feature) {
        return modelId != null && enabled(feature);
    }
}
