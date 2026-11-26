package com.summit.dp.user_configs.application.vo;

import com.summit.dp.shared.model.WorkspaceType;
import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import com.summit.dp.user_configs.domain.model.UserConfig;

/**
 * 单例本地设置的只读投影（{@code user_configs} 单例行）。
 *
 * <p>供基础设施类（{@code SettingsProvider} 的使用方）读取「读一项设置」，
 * 与面向前端的 {@code UserConfigVO} 解耦：这里只暴露运行时真正需要的字段，
 * 且档位字段已是类型化枚举，使用方无需再各自解析字符串。</p>
 */
public record SettingsView(
        /* 工作空间运行类型；null 表示未配置，由使用方按各自缺省兜底。 */
        WorkspaceType workspaceType,
        /* 统一总权限档位；null 表示未配置。 */
        AgentPermissionMode permissionMode,
        /* 计划提醒上限；null 表示未配置。 */
        Integer planMaxReminders,
        /* 选中的模型 ID；null 表示未选择。 */
        Long modelId,
        /* 本实例全局选中的 Agent ID；null 表示未选择。 */
        Long agentId,
        /* 模型最大 Token 数；null 表示沿用模型/框架缺省。 */
        Integer maxTokens,
        /* 思考深度/推理等级；null 表示沿用模型/框架缺省。 */
        String reasoningEffort,
        /* 技能根目录的生效值（已由设置行/yaml 缺省解析过）；null 表示未启用 Skill。 */
        String skillDir,
        /* 团队规模上限的生效值（已由设置行/yaml 缺省解析过）；不会为 null。 */
        Integer teamSize,
        /* 专用压缩模型（关联 model_config.id）；null 表示沿用对话模型做摘要。 */
        Long compactModelId,
        Long imageModelId,
        Integer imageGenerationMaxCalls,
        /* 普通模型请求是否流式输出；已在投影时归一，不会为 null。 */
        boolean streamChat,
        /* 一次模型调用失败后的最大重放次数；已在投影时归一，不会为 null。0 = 不重试。 */
        int modelMaxRetries,
        /* 相邻两次重放的最长等待间隔毫秒数；已在投影时归一，不会为 null。 */
        int modelMaxRetryDelayMs,
        /* 非团队会话是否允许委派子代理；已在投影时归一，不会为 null。团队会话不受它影响。 */
        boolean subAgentMode,
        /* 执行收口后是否旁路自动沉淀记忆；已在投影时归一，不会为 null。 */
        boolean autoMemoryDistill
) {
    /**
     * 兼容既有调用：未配置专用压缩模型（沿用对话模型做摘要）。
     *
     * <p>投影对象多一个可选字段，不该逼着每个只关心「模型/权限」的调用方也写一个 null；
     * 但新增字段时必须检查这里，别让「不传」被误读成「显式关闭」。</p>
     */
    public SettingsView(WorkspaceType workspaceType, AgentPermissionMode permissionMode,
                        Integer planMaxReminders, Long modelId,
                        Long agentId, Integer maxTokens, String reasoningEffort, String skillDir,
                        Integer teamSize) {
        this(workspaceType, permissionMode, planMaxReminders, modelId, agentId, maxTokens,
                reasoningEffort, skillDir, teamSize, null);
    }

    public SettingsView(WorkspaceType workspaceType, AgentPermissionMode permissionMode,
                        Integer planMaxReminders, Long modelId,
                        Long agentId, Integer maxTokens, String reasoningEffort, String skillDir,
                        Integer teamSize, Long compactModelId) {
        this(workspaceType, permissionMode, planMaxReminders, modelId, agentId, maxTokens,
                reasoningEffort, skillDir, teamSize, compactModelId, null, UserConfig.DEFAULT_IMAGE_GENERATION_MAX_CALLS);
    }

    public SettingsView(WorkspaceType workspaceType, AgentPermissionMode permissionMode,
                        Integer planMaxReminders, Long modelId,
                        Long agentId, Integer maxTokens, String reasoningEffort, String skillDir,
                        Integer teamSize, Long compactModelId, Long imageModelId, Integer imageGenerationMaxCalls) {
        this(workspaceType, permissionMode, planMaxReminders, modelId, agentId, maxTokens,
                reasoningEffort, skillDir, teamSize, compactModelId, imageModelId, imageGenerationMaxCalls,
                UserConfig.DEFAULT_STREAM_CHAT, UserConfig.DEFAULT_MODEL_RETRIES,
                UserConfig.DEFAULT_MODEL_RETRY_DELAY_MS, UserConfig.DEFAULT_SUB_AGENT_MODE,
                UserConfig.DEFAULT_AUTO_MEMORY_DISTILL);
    }

    /**
     * 只关心流式开关的调用方（历史签名）：重试参数取缺省。
     *
     * <p>保留这个构造器是为了不改动既有调用点；新增的字段都必须在这里给出显式缺省，
     * 漏一个就会变成编译错误而不是静默的「跟着框架默认跑」。</p>
     */
    public SettingsView(WorkspaceType workspaceType, AgentPermissionMode permissionMode,
                        Integer planMaxReminders, Long modelId,
                        Long agentId, Integer maxTokens, String reasoningEffort, String skillDir,
                        Integer teamSize, Long compactModelId, Long imageModelId, Integer imageGenerationMaxCalls,
                        boolean streamChat) {
        this(workspaceType, permissionMode, planMaxReminders, modelId, agentId, maxTokens,
                reasoningEffort, skillDir, teamSize, compactModelId, imageModelId, imageGenerationMaxCalls,
                streamChat, UserConfig.DEFAULT_MODEL_RETRIES, UserConfig.DEFAULT_MODEL_RETRY_DELAY_MS,
                UserConfig.DEFAULT_SUB_AGENT_MODE, UserConfig.DEFAULT_AUTO_MEMORY_DISTILL);
    }

    public SettingsView(WorkspaceType workspaceType, AgentPermissionMode permissionMode,
                        Integer planMaxReminders, Long modelId,
                        Long agentId, Integer maxTokens, String reasoningEffort, String skillDir,
                        Integer teamSize, Long compactModelId, Long imageModelId, Integer imageGenerationMaxCalls,
                        boolean streamChat, int modelMaxRetries, int modelMaxRetryDelayMs, boolean subAgentMode) {
        this(workspaceType, permissionMode, planMaxReminders, modelId, agentId, maxTokens,
                reasoningEffort, skillDir, teamSize, compactModelId, imageModelId, imageGenerationMaxCalls,
                streamChat, modelMaxRetries, modelMaxRetryDelayMs, subAgentMode,
                UserConfig.DEFAULT_AUTO_MEMORY_DISTILL);
    }
}
