package com.summit.lx.user_configs.application.service;

import com.summit.core.conf.ReasoningEffortPreset;
import com.summit.lx.shared.local.LocalInstance;
import com.summit.lx.shared.model.TranscriptionMode;
import com.summit.lx.shared.model.WorkspaceType;
import com.summit.lx.user_configs.application.vo.BypassSettings;
import com.summit.lx.user_configs.application.vo.SettingsView;
import com.summit.lx.user_configs.domain.model.BrowserSettings;
import com.summit.lx.user_configs.domain.model.BypassFeature;
import com.summit.lx.user_configs.domain.model.UserConfig;
import com.summit.lx.user_configs.domain.repository.UserConfigRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * {@link SettingsProvider} 的默认实现：读取 {@code user_configs} 单例行
 * （主键 = {@link LocalInstance#SETTINGS_ROW_ID}）并投影为 {@link SettingsView}。
 *
 * <p>无设置行时返回与 {@link UserConfig#defaultConfig()} 同源的默认视图，
 * 保证全新环境「启动即可用」，而不是把缺省判断摊给每个使用方。</p>
 *
 * <p>{@code skillDir}/{@code teamSize} 是「yaml 只作缺省、设置行才是真源」的两项，
 * 回落判断统一收在这里 —— 否则每个使用方各写一遍，改一处必漏一处。</p>
 */
@Component
public class DefaultSettingsProvider implements SettingsProvider {

    private final UserConfigRepository userConfigRepository;

    /** Skill 根目录的 yaml 缺省；置空即关闭该能力，故保留原始串、投影时再转成 null。 */
    private final String defaultSkillDir;

    /** 团队规模上限的 yaml 缺省。 */
    private final int defaultTeamSize;

    /**
     * 项目 wiki 篇数上限的 yaml 缺省。
     *
     * <p>只读同一个键 {@code lingxi.memory.wiki.max-entries}：真源在 yaml，这里仅在
     * 「yaml 也没有」时兜住，避免设置行与消费方各算一套缺省。</p>
     */
    @Value("${lingxi.memory.wiki.max-entries:30}")
    private int defaultWikiMaxEntries;

    /** 单篇 wiki 高水位 token 的 yaml 缺省，与 {@code lingxi.memory.wiki.max-tokens} 同键。 */
    @Value("${lingxi.memory.wiki.max-tokens:3000}")
    private int defaultWikiMaxTokens;

    /** Git 工作树根目录的 yaml 缺省，与 {@code lingxi.git.worktree.dir} 同键；缺省随 lingxi.home 换根。 */
    @Value("${lingxi.git.worktree.dir:}")
    private String defaultGitWorktreeDir;

    public DefaultSettingsProvider(UserConfigRepository userConfigRepository,
                                   @Value("${lingxi.skill.dir:}") String defaultSkillDir,
                                   @Value("${lingxi.team.max-member-size:10}") int defaultTeamSize) {
        this.userConfigRepository = userConfigRepository;
        this.defaultSkillDir = defaultSkillDir;
        this.defaultTeamSize = defaultTeamSize;
    }

    @Override
    public Optional<SettingsView> current() {
        return Optional.of(userConfigRepository.findSingleton()
                .map(this::toView)
                .orElseGet(this::defaultView));
    }

    /** 领域模型 → 只读投影；思考强度原样透出，未配置的两项回落到 yaml 缺省。 */
    SettingsView toView(UserConfig config) {
        if (config == null) {
            return defaultView();
        }
        UserConfig.WorkSpaceConfig workSpaceConfig = config.getWorkSpaceConfig();
        WorkspaceType workspaceType = workSpaceConfig == null ? null : workSpaceConfig.type();
        return SettingsView.builder()
                .workspaceType(workspaceType)
                .planMaxReminders(config.getPlanMaxReminders())
                .modelId(config.getModelId())
                .maxTokens(config.getMaxTokens())
                .contextWindowTokens(config.resolveContextWindow().getTokens())
                .reasoningEffort(config.getReasoningEffort())
                .skillDir(effectiveSkillDir(config.getSkillDir()))
                .loadGlobalSkills(config.resolveLoadGlobalSkills())
                .teamSize(config.getTeamSize() == null ? defaultTeamSize : config.getTeamSize())
                .wikiMaxEntries(config.getWikiMaxEntries() == null
                        ? defaultWikiMaxEntries : config.getWikiMaxEntries())
                .wikiMaxTokens(config.getWikiMaxTokens() == null
                        ? defaultWikiMaxTokens : config.getWikiMaxTokens())
                .bypass(toBypass(config))
                .imageModelId(config.getImageModelId())
                .imageGenerationMaxCalls(config.resolveImageGenerationMaxCalls())
                .speechModelId(config.getSpeechModelId())
                .speechMode(config.resolveSpeechMode())
                .localSpeechModelId(config.getLocalSpeechModelId())
                .transcriptionModelId(config.getTranscriptionModelId())
                .transcriptionMode(config.resolveTranscriptionMode())
                .localTranscriptionModelId(config.getLocalTranscriptionModelId())
                .transcriptionLanguage(config.getTranscriptionLanguage())
                .streamChat(config.resolveStreamChat())
                .modelMaxRetries(config.resolveModelMaxRetries())
                .modelMaxRetryDelayMs(config.resolveModelMaxRetryDelayMs())
                .subAgentMode(config.resolveSubAgentMode())
                .browserUaSanitization(config.resolveBrowserUaSanitization())
                .browserSettings(config.resolveBrowserSettings())
                .gitWorktreePath(effectiveGitWorktreePath(config.getGitWorktreePath()))
                .build();
    }

    /** 旁路配置投影：模型与思考强度原样透出，开关一律走读取侧归一，缺省即关闭。 */
    private static BypassSettings toBypass(UserConfig config) {
        return new BypassSettings(
                config.getBypassModelId(),
                config.getBypassReasoningEffort(),
                config.resolveBypassEnabled(BypassFeature.COMPACTION),
                config.resolveBypassEnabled(BypassFeature.PREDICTION),
                config.resolveBypassEnabled(BypassFeature.SESSION_NAMING),
                config.resolveBypassEnabled(BypassFeature.MEMORY_DISTILL));
    }

    /** 与 {@link UserConfig#defaultConfig()} 同源的缺省值；仅在设置行不存在时使用。 */
    SettingsView defaultView() {
        return SettingsView.builder()
                .workspaceType(WorkspaceType.hostDefault())
                .planMaxReminders(UserConfig.DEFAULT_PLAN_MAX_REMINDERS)
                .maxTokens(UserConfig.DEFAULT_MAX_TOKENS)
                .contextWindowTokens(UserConfig.DEFAULT_CONTEXT_WINDOW.getTokens())
                .reasoningEffort(ReasoningEffortPreset.LOW.value())
                .skillDir(effectiveSkillDir(null))
                .loadGlobalSkills(UserConfig.DEFAULT_LOAD_GLOBAL_SKILLS)
                .teamSize(defaultTeamSize)
                .wikiMaxEntries(defaultWikiMaxEntries)
                .wikiMaxTokens(defaultWikiMaxTokens)
                .bypass(BypassSettings.disabled())
                .imageGenerationMaxCalls(UserConfig.DEFAULT_IMAGE_GENERATION_MAX_CALLS)
                .speechMode(TranscriptionMode.DEFAULT)
                .transcriptionMode(TranscriptionMode.DEFAULT)
                .streamChat(UserConfig.DEFAULT_STREAM_CHAT)
                .modelMaxRetries(UserConfig.DEFAULT_MODEL_RETRIES)
                .modelMaxRetryDelayMs(UserConfig.DEFAULT_MODEL_RETRY_DELAY_MS)
                .subAgentMode(UserConfig.DEFAULT_SUB_AGENT_MODE)
                .browserUaSanitization(UserConfig.DEFAULT_BROWSER_UA_SANITIZATION)
                .browserSettings(BrowserSettings.defaults())
                .gitWorktreePath(effectiveGitWorktreePath(null))
                .build();
    }

    /** 设置行未指定时用 yaml 缺省；两者都没有（如单测直构）时用领域常量，落点始终非空。 */
    private String effectiveGitWorktreePath(String configured) {
        String effective = configured == null || configured.isBlank() ? defaultGitWorktreeDir : configured;
        return effective == null || effective.isBlank() ? UserConfig.DEFAULT_GIT_WORKTREE_PATH : effective.trim();
    }

    /** 设置行未指定时用 yaml 缺省；缺省为空串即「不提供 Skill」，投影成 null 交给使用方判断。 */
    private String effectiveSkillDir(String configured) {
        String effective = configured == null ? defaultSkillDir : configured;
        return effective == null || effective.isBlank() ? null : effective.trim();
    }
}
