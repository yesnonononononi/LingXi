package com.summit.lx.user_configs.infrastructure.repository;

import com.summit.ddd.infrastructure.repository.json.AbstractJsonRepository;
import com.summit.lx.shared.local.LocalInstance;
import com.summit.lx.shared.model.WorkspaceType;
import com.summit.lx.shared.model.ContextWindowPreset;
import com.summit.lx.shared.model.TranscriptionMode;
import com.summit.lx.user_configs.domain.model.BrowserSettings;
import com.summit.lx.user_configs.domain.model.CollectUrl;
import com.summit.lx.user_configs.domain.model.ProfileStats;
import com.summit.lx.user_configs.domain.model.UserConfig;
import com.summit.lx.user_configs.domain.repository.UserConfigRepository;
import com.summit.lx.user_configs.infrastructure.persistence.po.UserConfigPO;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Repository;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** UserConfig 仓储实现 */
@Repository
public class UserConfigRepositoryImpl extends AbstractJsonRepository<UserConfig, UserConfigPO>
        implements UserConfigRepository {

    public UserConfigRepositoryImpl(
            @Value("${lingxi.config.settings.path:${user.home}/.lingxi/config/settings.json}") String path) {
        super(Path.of(path), UserConfigPO.class);
    }

    @Override
    protected Long resolveId(UserConfigPO po) { return po.getId(); }

    @Override
    protected UserConfigPO prepareInsert(UserConfigPO po, long id) {
        if (id != LocalInstance.SETTINGS_ROW_ID) throw new IllegalArgumentException("用户配置 ID 必须为 1");
        po.setId(id);
        if (po.getCreateTime() == null) po.setCreateTime(Instant.now());
        po.setUpdateTime(Instant.now());
        return po;
    }

    @Override
    protected UserConfigPO prepareUpdate(UserConfigPO previous, UserConfigPO replacement) {
        replacement.setCreateTime(previous.getCreateTime());
        replacement.setUpdateTime(Instant.now());
        return replacement;
    }

    @Override
    protected UserConfig toModel(UserConfigPO po) {
        if (po == null) {
            return null;
        }
        String renderTheme = po.getUi().getTheme();

        UserConfigPO.Model model = po.getModel();
        return UserConfig.builder()
                .id(po.getId())
                .status(po.getStatus())
                .planMaxReminders(po.getPlan().getMaxReminders())
                .modelId(model.getId())
                .maxTokens(model.getMaxTokens())
                .reasoningEffort(model.getReasoningEffort())
                .workSpaceConfig(new UserConfig.WorkSpaceConfig(WorkspaceType.fromCode(po.getWorkspace().getType())))
                .renderTheme(renderTheme == null ? null : UserConfig.RenderTheme.valueOf(renderTheme))
                .fontScale(UserConfig.FontScale.fromString(po.getUi().getFontScale()))
                .contextWindow(ContextWindowPreset.fromValue(model.getContextWindow()))
                .dataDir(po.getStorage().getDataDir())
                .skillDir(po.getStorage().getSkillDir())
                .loadGlobalSkills(po.getStorage().getLoadGlobalSkills())
                .teamSize(po.getTeam().getMaxSize())
                .wikiMaxEntries(po.getMemory().getWikiMaxEntries())
                .wikiMaxTokens(po.getMemory().getWikiMaxTokens())
                .bypassModelId(po.getBypass().getModelId())
                .bypassReasoningEffort(po.getBypass().getReasoningEffort())
                .bypassCompaction(po.getBypass().getCompaction())
                .bypassPrediction(po.getBypass().getPrediction())
                .bypassSessionNaming(po.getBypass().getSessionNaming())
                .imageModelId(po.getMedia().getImage().getModelId())
                .imageGenerationMaxCalls(po.getMedia().getImage().getMaxCalls())
                .speechModelId(po.getMedia().getSpeech().getModelId())
                .speechMode(TranscriptionMode.fromString(po.getMedia().getSpeech().getMode()))
                .localSpeechModelId(po.getMedia().getSpeech().getLocalModelId())
                .transcriptionModelId(po.getMedia().getTranscription().getModelId())
                .transcriptionMode(TranscriptionMode.fromString(po.getMedia().getTranscription().getMode()))
                .localTranscriptionModelId(po.getMedia().getTranscription().getLocalModelId())
                .transcriptionLanguage(po.getMedia().getTranscription().getLanguage())
                .streamChat(model.getStreamChat())
                .subAgentMode(po.getTeam().getSubAgentMode())
                .browserUaSanitization(po.getBrowser().getUaSanitization())
                .keepAwake(po.getDesktop().getKeepAwake())
                .hideOnClose(po.getDesktop().getHideOnClose())
                .browserSettings(toBrowserSettings(po.getBrowser()))
                .collectUrls(toCollectUrls(po.getBrowser()))
                .profileStats(toProfileStats(po.getProfileStats()))
                .autoMemoryDistill(po.getBypass().getMemoryDistill())
                .modelMaxRetries(model.getRetry().getMaxRetries())
                .modelMaxRetryDelayMs(model.getRetry().getMaxDelayMs())
                .pluginPrefsJson(po.getPlugin().getPrefsJson())
                .gitWorktreePath(po.getGit().getWorktreePath())
                .createAt(po.getCreateTime())
                .updateAt(po.getUpdateTime())
                .build();
    }

    @Override
    protected UserConfigPO toPO(UserConfig model) {
        if (model == null) {
            return null;
        }

        UserConfig.WorkSpaceConfig workSpaceConfig = model.getWorkSpaceConfig();
        WorkspaceType type = workSpaceConfig == null ? null : workSpaceConfig.type();
        ContextWindowPreset contextWindow = model.getContextWindow();
        UserConfig.RenderTheme theme = model.getRenderTheme();

        return UserConfigPO.builder()
                .id(model.getId())
                .status(model.getStatus())
                .workspace(UserConfigPO.Workspace.builder()
                        .type(type == null ? null : type.code())
                        .build())
                .model(UserConfigPO.Model.builder()
                        .id(model.getModelId())
                        .maxTokens(model.getMaxTokens())
                        .reasoningEffort(model.getReasoningEffort())
                        .contextWindow(contextWindow == null ? null : contextWindow.getValue())
                        .streamChat(model.getStreamChat())
                        .retry(UserConfigPO.Model.Retry.builder()
                                .maxRetries(model.getModelMaxRetries())
                                .maxDelayMs(model.getModelMaxRetryDelayMs())
                                .build())
                        .build())
                .bypass(UserConfigPO.Bypass.builder()
                        .modelId(model.getBypassModelId())
                        .reasoningEffort(model.getBypassReasoningEffort())
                        .compaction(model.getBypassCompaction())
                        .prediction(model.getBypassPrediction())
                        .sessionNaming(model.getBypassSessionNaming())
                        .memoryDistill(model.getAutoMemoryDistill())
                        .build())
                .media(UserConfigPO.Media.builder()
                        .image(UserConfigPO.Media.Image.builder()
                                .modelId(model.getImageModelId())
                                .maxCalls(model.getImageGenerationMaxCalls())
                                .build())
                        .speech(UserConfigPO.Media.Speech.builder()
                                .modelId(model.getSpeechModelId())
                                .mode(model.getSpeechMode() == null ? null : model.getSpeechMode().name())
                                .localModelId(model.getLocalSpeechModelId())
                                .build())
                        .transcription(UserConfigPO.Media.Transcription.builder()
                                .modelId(model.getTranscriptionModelId())
                                .mode(model.getTranscriptionMode() == null ? null : model.getTranscriptionMode().name())
                                .localModelId(model.getLocalTranscriptionModelId())
                                .language(model.getTranscriptionLanguage())
                                .build())
                        .build())
                .team(UserConfigPO.Team.builder()
                        .maxSize(model.getTeamSize())
                        .subAgentMode(model.getSubAgentMode())
                        .build())
                .plan(UserConfigPO.Plan.builder()
                        .maxReminders(model.getPlanMaxReminders())
                        .build())
                .memory(UserConfigPO.Memory.builder()
                        .wikiMaxEntries(model.getWikiMaxEntries())
                        .wikiMaxTokens(model.getWikiMaxTokens())
                        .build())
                .ui(UserConfigPO.Ui.builder()
                        .theme(theme == null ? null : theme.name())
                        .fontScale(model.getFontScale() == null ? null : model.getFontScale().name())
                        .build())
                .storage(UserConfigPO.Storage.builder()
                        .dataDir(model.getDataDir())
                        .skillDir(model.getSkillDir())
                        .loadGlobalSkills(model.getLoadGlobalSkills())
                        .build())
                .plugin(UserConfigPO.Plugin.builder()
                        .prefsJson(model.getPluginPrefsJson())
                        .build())
                .git(UserConfigPO.Git.builder()
                        .worktreePath(model.getGitWorktreePath())
                        .build())
                .browser(toBrowserPO(model.getBrowserUaSanitization(), model.getBrowserSettings(),
                        model.resolveCollectUrls()))
                .desktop(UserConfigPO.Desktop.builder()
                        .keepAwake(model.getKeepAwake())
                        .hideOnClose(model.getHideOnClose())
                        .build())
                .profileStats(toProfileStatsPO(model.getProfileStats()))
                .createTime(model.getCreateAt())
                .updateTime(model.getUpdateAt())
                .build();
    }

    @Override
    public Optional<UserConfig> findSingleton() {
        return findById(LocalInstance.SETTINGS_ROW_ID);
    }

    private static ProfileStats toProfileStats(UserConfigPO.ProfileStats po) {
        if (po == null) {
            return null;
        }
        return ProfileStats.builder()
                .includeAutomation(po.getIncludeAutomation())
                .dailyAlertEnabled(po.getDailyAlertEnabled())
                .dailyAlertThresholdTokens(po.getDailyAlertThresholdTokens())
                .weekStartsOn(po.getWeekStartsOn())
                .heatmapPalette(po.getHeatmapPalette())
                .businessTimeZone(po.getBusinessTimeZone())
                .build();
    }

    /** 域字段全为 null 时不落盘（settings.json 不写空分组）；写过半个字段的补丁则按已归一值整体写出。 */
    private static UserConfigPO.ProfileStats toProfileStatsPO(ProfileStats stats) {
        if (stats == null) {
            return null;
        }
        return UserConfigPO.ProfileStats.builder()
                .includeAutomation(stats.getIncludeAutomation())
                .dailyAlertEnabled(stats.getDailyAlertEnabled())
                .dailyAlertThresholdTokens(stats.getDailyAlertThresholdTokens())
                .weekStartsOn(stats.getWeekStartsOn())
                .heatmapPalette(stats.getHeatmapPalette())
                .businessTimeZone(stats.getBusinessTimeZone())
                .build();
    }

    private static BrowserSettings toBrowserSettings(UserConfigPO.Browser browser) {
        if (browser == null) {
            return null;
        }
        return BrowserSettings.builder()
                .autoOpenPanel(browser.getAutoOpenPanel())
                .showAgentHud(browser.getShowAgentHud())
                .actionTimeoutSec(browser.getActionTimeoutSec())
                .allowLocalNetwork(browser.getAllowLocalNetwork())
                .blockedDomains(browser.getBlockedDomains())
                .confirmSensitiveActions(browser.getConfirmSensitiveActions())
                .searchEngine(browser.getSearchEngine())
                .customSearchUrl(browser.getCustomSearchUrl())
                .newWindowBehavior(browser.getNewWindowBehavior())
                .defaultZoom(browser.getDefaultZoom())
                .allowDevtools(browser.getAllowDevtools())
                .proxyUrl(browser.getProxyUrl())
                .build();
    }

    private static UserConfigPO.Browser toBrowserPO(Boolean uaSanitization, BrowserSettings settings,
                                                    List<CollectUrl> collectUrls) {
        UserConfigPO.Browser.BrowserBuilder builder = UserConfigPO.Browser.builder()
                .uaSanitization(uaSanitization)
                .collectUrls(toCollectUrlPOs(collectUrls));
        if (settings != null) {
            builder.autoOpenPanel(settings.getAutoOpenPanel())
                    .showAgentHud(settings.getShowAgentHud())
                    .actionTimeoutSec(settings.getActionTimeoutSec())
                    .allowLocalNetwork(settings.getAllowLocalNetwork())
                    .blockedDomains(settings.getBlockedDomains())
                    .confirmSensitiveActions(settings.getConfirmSensitiveActions())
                    .searchEngine(settings.getSearchEngine())
                    .customSearchUrl(settings.getCustomSearchUrl())
                    .newWindowBehavior(settings.getNewWindowBehavior())
                    .defaultZoom(settings.getDefaultZoom())
                    .allowDevtools(settings.getAllowDevtools())
                    .proxyUrl(settings.getProxyUrl());
        }
        return builder.build();
    }

    /** 收藏列表为空时返回 null：未收藏过网址就不往 settings.json 里写一条空数组。 */
    private static List<UserConfigPO.Browser.CollectUrl> toCollectUrlPOs(List<CollectUrl> collectUrls) {
        if (collectUrls == null || collectUrls.isEmpty()) {
            return null;
        }
        return collectUrls.stream()
                .map(item -> UserConfigPO.Browser.CollectUrl.builder()
                        .url(item.getUrl())
                        .title(item.getTitle())
                        .favicon(item.getFavicon())
                        .createdAt(item.getCreatedAt())
                        .build())
                .toList();
    }

    private static List<CollectUrl> toCollectUrls(UserConfigPO.Browser browser) {
        if (browser == null || browser.getCollectUrls() == null) {
            return null;
        }
        return browser.getCollectUrls().stream()
                .map(item -> CollectUrl.builder()
                        .url(item.getUrl())
                        .title(item.getTitle())
                        .favicon(item.getFavicon())
                        .createdAt(item.getCreatedAt())
                        .build())
                .toList();
    }
}
