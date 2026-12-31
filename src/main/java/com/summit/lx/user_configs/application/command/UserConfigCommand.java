package com.summit.lx.user_configs.application.command;

import com.summit.lx.user_configs.domain.model.BrowserSettings;
import com.summit.lx.user_configs.domain.model.CollectUrl;
import com.summit.lx.user_configs.domain.model.ProfileStats;
import lombok.Builder;

import java.util.List;

/**
 * UserConfig 应用层命令：全字段可选，{@code null} 或 present 标记为假一律表示「保持原值」。
 *
 * <p>字段多且各调用点只关心其中几项，构造统一走 {@link #builder()}：手写位置参数重载会让
 * 「加一个设置项」变成「改一串构造调用」，还极易把布尔位错配。</p>
 */
@Builder
public record UserConfigCommand(
        Long id,
        Integer planMaxReminders,
        Long modelId,
        String workspaceType,
        Integer maxTokens,
        String reasoningEffort,
        String renderTheme,
        String dataDir,
        String skillDir,
        /** 是否自动加载全局技能清单（~/.agents/skills）；null 表示保持原值。 */
        Boolean loadGlobalSkills,
        Integer teamSize,
        /** 文本旁路模型；显式传 null 才清除，靠 {@link #bypassModelIdPresent} 区分「没传」。 */
        Long bypassModelId,
        boolean bypassModelIdPresent,
        /** 旁路调用的思考强度；显式传 null 才回到「沿用全局」，靠 {@link #bypassReasoningEffortPresent} 区分「没传」。 */
        String bypassReasoningEffort,
        boolean bypassReasoningEffortPresent,
        /** 旁路开关：上下文压缩 / 指令预测 / 会话命名；null 表示保持原值。 */
        Boolean bypassCompaction,
        Boolean bypassPrediction,
        Boolean bypassSessionNaming,
        String fontScale,
        boolean fontScalePresent,
        Long imageModelId,
        boolean imageModelIdPresent,
        Integer imageGenerationMaxCalls,
        /** 语音合成模型；显式传 null 才清除，靠 {@link #speechModelIdPresent} 区分「没传」。 */
        Long speechModelId,
        boolean speechModelIdPresent,
        /** 语音朗读模式（CLOUD/LOCAL）；靠 {@link #speechModePresent} 区分「没传」。 */
        String speechMode,
        boolean speechModePresent,
        /** 本地语音朗读模型 ID；靠 {@link #localSpeechModelIdPresent} 区分「没传」。 */
        String localSpeechModelId,
        boolean localSpeechModelIdPresent,
        /** 语音识别模型；显式传 null 才清除，靠 {@link #transcriptionModelIdPresent} 区分「没传」。 */
        Long transcriptionModelId,
        boolean transcriptionModelIdPresent,
        /** 语音识别模式（CLOUD/LOCAL）；靠 {@link #transcriptionModePresent} 区分「没传」。 */
        String transcriptionMode,
        boolean transcriptionModePresent,
        /** 本地语音识别模型 ID；靠 {@link #localTranscriptionModelIdPresent} 区分「没传」。 */
        String localTranscriptionModelId,
        boolean localTranscriptionModelIdPresent,
        /** 识别语言代码（null 或 auto 表示自动检测）；靠 {@link #transcriptionLanguagePresent} 区分「没传」。 */
        String transcriptionLanguage,
        boolean transcriptionLanguagePresent,
        Boolean streamChat,
        boolean streamChatPresent,
        String pluginPrefsJson,
        boolean pluginPrefsJsonPresent,
        /** Git 工作树根目录；显式 null/空串回到缺省，靠 {@link #gitWorktreePathPresent} 区分「没传」。 */
        String gitWorktreePath,
        boolean gitWorktreePathPresent,
        Integer modelMaxRetries,
        Integer modelMaxRetryDelayMs,
        Boolean subAgentMode,
        Boolean browserUaSanitization,
        /** 桌面宿主行为：防止休眠 / 关闭窗口时隐藏到托盘；null 表示保持原值。 */
        Boolean keepAwake,
        Boolean hideOnClose,
        BrowserSettings browserSettings,
        /** 网址收藏列表（整表替换）；null 表示保持原值。 */
        List<CollectUrl> collectUrls,
        Boolean autoMemoryDistill,
        /** 项目 wiki 篇数上限；null 表示保持原值。 */
        Integer wikiMaxEntries,
        /** 单篇 wiki 高水位 token 上限；null 表示保持原值。 */
        Integer wikiMaxTokens,
        /** 上下文窗口档位（256k/300k/512k/1m）；null 或空串表示回到未设置（默认 256K）。 */
        String contextWindow,
        /** 用量统计偏好局部补丁；null 表示保持原值。 */
        ProfileStats profileStats
) {
}
