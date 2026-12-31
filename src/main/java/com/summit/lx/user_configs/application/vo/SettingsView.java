package com.summit.lx.user_configs.application.vo;

import com.summit.lx.shared.model.TranscriptionMode;
import com.summit.lx.shared.model.WorkspaceType;
import com.summit.lx.user_configs.domain.model.BrowserSettings;
import com.summit.lx.user_configs.domain.model.UserConfig;
import lombok.Builder;

/**
 * 单例本地设置的只读投影（{@code settings.json} 的单例记录）。
 *
 * <p>供基础设施类（{@code SettingsProvider} 的使用方）读取「读一项设置」，
 * 与面向前端的 {@code UserConfigVO} 解耦：这里只暴露运行时真正需要的字段，
 * 且档位字段已是类型化枚举，使用方无需再各自解析字符串。</p>
 *
 * <p>构造统一走 {@link #builder()}：本类字段多且历史调用点只关心其中几项，
 * 手写重载会随字段增长变成「改一处构造、编译报一串」的样板。{@code bypass} 在紧凑构造器里
 * 归一为非 null，使用方不必各自判空。</p>
 */
@Builder
public record SettingsView(
        /* 工作空间运行类型；null 表示未配置，由使用方按各自缺省兜底。 */
        WorkspaceType workspaceType,
        /* 计划提醒上限；null 表示未配置。 */
        Integer planMaxReminders,
        /* 选中的模型 ID；null 表示未选择。 */
        Long modelId,
        /* 模型最大 Token 数；null 表示沿用模型/框架缺省。 */
        Integer maxTokens,
        /* 单次模型请求的输入预算（上下文窗口档位换算后的 token 数）；已在投影时归一，不会为 null。 */
        int contextWindowTokens,
        /* 思考深度/推理等级；null 表示沿用模型/框架缺省。 */
        String reasoningEffort,
        /* 技能根目录的生效值（已由设置行/yaml 缺省解析过）；null 表示未启用 Skill。 */
        String skillDir,
        /* 团队规模上限的生效值（已由设置行/yaml 缺省解析过）；不会为 null。 */
        Integer teamSize,
        /* 项目 wiki 篇数上限的生效值（已由设置行/yaml 缺省解析过）；不会为 null。 */
        Integer wikiMaxEntries,
        /* 单篇 wiki 高水位 token 上限的生效值（已由设置行/yaml 缺省解析过）；不会为 null。 */
        Integer wikiMaxTokens,
        /* 旁路配置：一个旁路模型 + 每个功能一个开关；已在投影时归一，不会为 null。 */
        BypassSettings bypass,
        /* 生图模型（关联 model_config.id）；null 表示未启用生图工具。 */
        Long imageModelId,
        /* 每次执行的生图调用上限；已在投影时归一，不会为 null。 */
        Integer imageGenerationMaxCalls,
        /* 语音合成模型（关联 model_config.id）；null 表示不朗读。 */
        Long speechModelId,
        /* 语音朗读模式；已在投影时归一，不会为 null。 */
        TranscriptionMode speechMode,
        /* 本地语音朗读模型 ID；null 表示未选中。 */
        String localSpeechModelId,
        /* 语音识别模型（关联 model_config.id）；null 表示不支持语音输入。 */
        Long transcriptionModelId,
        /* 语音识别模式；已在投影时归一，不会为 null。 */
        TranscriptionMode transcriptionMode,
        /* 本地语音识别模型 ID；null 表示未选中。 */
        String localTranscriptionModelId,
        /* 语音识别语言代码；null 表示自动检测。 */
        String transcriptionLanguage,
        /* 普通模型请求是否流式输出；已在投影时归一，不会为 null。 */
        boolean streamChat,
        /* 一次模型调用失败后的最大重放次数；已在投影时归一，不会为 null。0 = 不重试。 */
        int modelMaxRetries,
        /* 相邻两次重放的最长等待间隔毫秒数；已在投影时归一，不会为 null。 */
        int modelMaxRetryDelayMs,
        /* 非团队会话是否允许委派子代理；已在投影时归一，不会为 null。团队会话不受它影响。 */
        boolean subAgentMode,
        /* 内嵌浏览器是否开启 UA 清洗；已在投影时归一，不会为 null。 */
        boolean browserUaSanitization,
        /* 浏览器与自动化偏好；已在投影时归一，不会为 null。 */
        BrowserSettings browserSettings,
        /* Git 工作树根目录的生效值（设置行 git.worktreePath 或 yaml 缺省）；不会为 null。 */
        String gitWorktreePath,
        /* 是否把全局技能清单（~/.agents/skills）一并当技能根；未设置时已归一为开启，不会为 null。 */
        Boolean loadGlobalSkills
) {
    public SettingsView {
        if (bypass == null) {
            bypass = BypassSettings.disabled();
        }
        if (browserSettings == null) {
            browserSettings = BrowserSettings.defaults();
        }
        if (gitWorktreePath == null || gitWorktreePath.isBlank()) {
            gitWorktreePath = UserConfig.DEFAULT_GIT_WORKTREE_PATH;
        }
        // 未给预算（含手写测试构造）一律按 256K 归一：窗口预算为正数才能落到框架 ContextWindow。
        if (contextWindowTokens <= 0) {
            contextWindowTokens = UserConfig.DEFAULT_CONTEXT_WINDOW.getTokens();
        }
        if (speechMode == null) {
            speechMode = TranscriptionMode.DEFAULT;
        }
        if (transcriptionMode == null) {
            transcriptionMode = TranscriptionMode.DEFAULT;
        }
        if (loadGlobalSkills == null) {
            loadGlobalSkills = UserConfig.DEFAULT_LOAD_GLOBAL_SKILLS;
        }
    }
}
