package com.summit.dp.user_configs.infrastructure.repository;

import com.summit.ddd.infrastructure.repository.json.AbstractJsonRepository;
import com.summit.dp.shared.local.LocalInstance;
import com.summit.dp.shared.model.WorkspaceType;
import com.summit.dp.shared.model.ReasoningEffort;
import com.summit.dp.shared.model.ContextWindowPreset;
import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import com.summit.dp.user_configs.domain.model.UserConfig;
import com.summit.dp.user_configs.domain.repository.UserConfigRepository;
import com.summit.dp.user_configs.infrastructure.persistence.po.UserConfigPO;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Repository;

import java.nio.file.Path;
import java.time.Instant;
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
        String renderTheme = po.getRenderTheme();

        AgentPermissionMode permissionMode = po.getPermissionMode() != null && !po.getPermissionMode().isBlank()
                ? AgentPermissionMode.parse(po.getPermissionMode())
                : (po.getAccessMode() != null || po.getCommandApprovalPolicy() != null
                        ? AgentPermissionMode.fromLegacy(po.getAccessMode(), po.getCommandApprovalPolicy())
                        : AgentPermissionMode.DEFAULT);

        return UserConfig.builder()
                .id(po.getId())
                .status(po.getStatus())
                .permissionMode(permissionMode)
                .planMaxReminders(po.getPlanMaxReminders())
                .modelId(po.getModelId())
                .maxTokens(po.getMaxTokens())
                .reasoningEffort(ReasoningEffort.fromValue(po.getReasoningEffort()))
                .workSpaceConfig(new UserConfig.WorkSpaceConfig(WorkspaceType.fromCode(po.getWorkspaceType())))
                .renderTheme(renderTheme == null ? null :UserConfig.RenderTheme.valueOf(renderTheme))
                .fontScale(UserConfig.FontScale.fromString(po.getFontScale()))
                .contextWindow(ContextWindowPreset.fromValue(po.getContextWindow()))
                .dataDir(po.getDataDir())
                .skillDir(po.getSkillDir())
                .teamSize(po.getTeamSize())
                .wikiMaxEntries(po.getWikiMaxEntries())
                .wikiMaxTokens(po.getWikiMaxTokens())
                .bypassModelId(po.getBypassModelId())
                .bypassCompaction(po.getBypassCompaction())
                .bypassPrediction(po.getBypassPrediction())
                .bypassSessionNaming(po.getBypassSessionNaming())
                .imageModelId(po.getImageModelId())
                .imageGenerationMaxCalls(po.getImageGenerationMaxCalls())
                .speechModelId(po.getSpeechModelId())
                .transcriptionModelId(po.getTranscriptionModelId())
                .streamChat(po.getStreamChat())
                .subAgentMode(po.getSubAgentMode())
                .autoMemoryDistill(po.getAutoMemoryDistill())
                .modelMaxRetries(po.getModelMaxRetries())
                .modelMaxRetryDelayMs(po.getModelMaxRetryDelayMs())
                .pluginPrefsJson(po.getPluginPrefsJson())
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

        return UserConfigPO.builder()
                .id(model.getId())
                .status(model.getStatus())
                .permissionMode(model.getPermissionMode() == null ? null : model.getPermissionMode().name())
                .planMaxReminders(model.getPlanMaxReminders())
                .modelId(model.getModelId())
                .maxTokens(model.getMaxTokens())
                .reasoningEffort(model.getReasoningEffort() == null ? null : model.getReasoningEffort().getValue())
                .workspaceType(type == null ? null :type.code())
                .renderTheme(model.getRenderTheme() == null ? null : model.getRenderTheme().name())
                .fontScale(model.getFontScale() == null ? null : model.getFontScale().name())
                .contextWindow(model.getContextWindow() == null ? null : model.getContextWindow().getValue())
                .dataDir(model.getDataDir())
                .skillDir(model.getSkillDir())
                .teamSize(model.getTeamSize())
                .wikiMaxEntries(model.getWikiMaxEntries())
                .wikiMaxTokens(model.getWikiMaxTokens())
                .bypassModelId(model.getBypassModelId())
                .bypassCompaction(model.getBypassCompaction())
                .bypassPrediction(model.getBypassPrediction())
                .bypassSessionNaming(model.getBypassSessionNaming())
                .imageModelId(model.getImageModelId())
                .imageGenerationMaxCalls(model.getImageGenerationMaxCalls())
                .speechModelId(model.getSpeechModelId())
                .transcriptionModelId(model.getTranscriptionModelId())
                .streamChat(model.getStreamChat())
                .subAgentMode(model.getSubAgentMode())
                .autoMemoryDistill(model.getAutoMemoryDistill())
                .modelMaxRetries(model.getModelMaxRetries())
                .modelMaxRetryDelayMs(model.getModelMaxRetryDelayMs())
                .pluginPrefsJson(model.getPluginPrefsJson())
                .createTime(model.getCreateAt())
                .updateTime(model.getUpdateAt())
                .build();
    }

    @Override
    public Optional<UserConfig> findSingleton() {
        return findById(LocalInstance.SETTINGS_ROW_ID);
    }
}
