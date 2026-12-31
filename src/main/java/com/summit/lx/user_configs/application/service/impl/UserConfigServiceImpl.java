package com.summit.lx.user_configs.application.service.impl;

import com.summit.ddd.application.vo.Result;
import com.summit.lx.model.application.service.ModelService;
import com.summit.lx.model.application.vo.ModelConfigVO;
import com.summit.lx.model.domain.model.ModelCapability;
import com.summit.lx.shared.event.ContextWindowChangedEvent;
import com.summit.lx.shared.event.TranscriptionConfigChangedEvent;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.local.LocalInstance;
import com.summit.lx.shared.model.TranscriptionMode;
import com.summit.lx.shared.model.WorkspaceType;
import com.summit.lx.user_configs.application.command.UserConfigCommand;
import com.summit.lx.user_configs.application.service.SettingsProvider;
import com.summit.lx.user_configs.application.service.UserConfigService;
import com.summit.lx.user_configs.application.vo.SettingsView;
import com.summit.lx.user_configs.application.vo.UserConfigVO;
import com.summit.lx.user_configs.domain.model.BypassFeature;
import com.summit.lx.user_configs.domain.model.UserConfig;
import com.summit.lx.user_configs.domain.repository.UserConfigRepository;
import com.summit.lx.user_configs.infrastructure.fs.SettingsDirectoryMigrator;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;

/**
 * UserConfig 应用层服务实现。
 *
 * <p><b>单例行定位</b>：配置按 {@link LocalInstance#SETTINGS_ROW_ID}（主键=1）读写，
 * 不再按用户定位。首次读取无行时落一条默认行，保证「启动即可用」。</p>
 */
@Service
@Slf4j
public class UserConfigServiceImpl implements UserConfigService {
    private final UserConfigRepository repository;
    /**
     * 校验 modelId 存在性：模型业务在 model 模块，这里只借它的断言，不复制规则。
     */
    private final ModelService modelService;
    /** skillDir / teamSize 的生效值来源（已含 yaml 缺省），避免本类再写一遍回落判断。 */
    private final SettingsProvider settingsProvider;
    /** 改目录时负责把现有内容搬到新目录；搬成功才允许落库。 */
    private final SettingsDirectoryMigrator directoryMigrator;
    /** 窗口档位变更通知发布器。 */
    private final ApplicationEventPublisher eventPublisher;

    @Autowired
    public UserConfigServiceImpl(UserConfigRepository repository,
                                 ModelService modelService,
                                 SettingsProvider settingsProvider,
                                 SettingsDirectoryMigrator directoryMigrator,
                                 ApplicationEventPublisher eventPublisher) {
        this.repository = repository;
        this.modelService = modelService;
        this.settingsProvider = settingsProvider;
        this.directoryMigrator = directoryMigrator;
        this.eventPublisher = eventPublisher;
    }

    /** 未经 Spring 装配直构（单测）时的入口：无监听者，窗口变更不外发。 */
    public UserConfigServiceImpl(UserConfigRepository repository,
                                 ModelService modelService,
                                 SettingsProvider settingsProvider,
                                 SettingsDirectoryMigrator directoryMigrator) {
        this(repository, modelService, settingsProvider, directoryMigrator, event -> { });
    }

    /**
     * 本进程实际打开的库目录：启动时绑定一次，且启动前已由 bootstrap 用设置行的值覆盖配置项，
     * 所以它天然是「本次运行真正生效的目录」—— 改设置后两者不等，就是「待重启」。
     */
    @Value("${lingxi.data.dir}")
    private String activeDataDir;

    @Override
    public Result<UserConfigVO> current() {
        UserConfig config = repository.findSingleton().orElse(null);
        if (config == null) {
            // 首次读取落默认行：defaultConfig 显式带主键 1（表列非自增且有
            // CHECK (id = 1)），不会出现「自增落行 ≠ 1、下次仍读不到」的循环。
            config = UserConfig.defaultConfig();
            repository.save(config);
        }
        return Result.success(toVO(config, settingsProvider.current().orElse(null)));
    }

    @Override
    public Result<Void> update(UserConfigCommand command) {
        if (command == null)
            throw new ClientException("配置更新参数不能为空");
        // 设置模型前先校验存在性：否则可以把 model_id 指向不存在的模型，
        // 后续聊天链路会拿着无效的模型配置发起调用。
        assertModelAccessible(command.modelId());
        // 旁路模型同样只能在「模型存在且凭据齐备」时才落库：
        // 否则每次压缩/预测都在运行时抛错，而错误出现在一轮对话的中途，用户根本无从定位。
        assertBypassModelUsable(command.bypassModelId(), command.bypassModelIdPresent());
        if (command.imageModelIdPresent() && command.imageModelId() != null) {
            ModelConfigVO image = modelService.findById(command.imageModelId()).getData();
            throwIf(image == null || image.getCapability() != ModelCapability.IMAGE,
                    "生图模型必须选择用途为生图的模型，请在模型高级选项中设置接口用途");
            throwIf(!image.isCredentialConfigured(), "生图模型缺少可用的 API 凭据，请先补全密钥");
        }
        throwIf(command.imageGenerationMaxCalls() != null && (command.imageGenerationMaxCalls() < 0
                        || command.imageGenerationMaxCalls() > UserConfig.MAX_IMAGE_GENERATION_CALLS),
                "每次执行的生图次数必须在 0~" + UserConfig.MAX_IMAGE_GENERATION_CALLS + " 之间");
        assertAudioModelUsable(command.speechModelId(), command.speechModelIdPresent(), "朗读模型",
                ModelCapability.AUDIO_SPEECH);
        assertAudioModelUsable(command.transcriptionModelId(), command.transcriptionModelIdPresent(), "语音输入模型",
                ModelCapability.AUDIO_TRANSCRIPTION);
        // INSERT/UPDATE 按「行是否存在」判断，不能按 id 是否为 null 判断：
        // 默认配置自带主键 1，若按 id 判空会误走 UPDATE，在无行时静默影响 0 行。
        Optional<UserConfig> existing = repository.findSingleton();
        UserConfig baseline = existing.orElseGet(UserConfig::defaultConfig);
        int previousContextWindowTokens = baseline.resolveContextWindow().getTokens();
        TranscriptionMode previousTranscriptionMode = baseline.resolveTranscriptionMode();
        String previousLocalTranscriptionModelId = baseline.getLocalTranscriptionModelId();
        String previousTranscriptionLanguage = baseline.getTranscriptionLanguage();
        // 开关与模型配置解耦：开关开着但旁路模型没配不拦截保存，只由前端给出警告 ——
        // 运行时会因为旁路不 active 而跳过，用户随时补配模型即可生效，不必再走一遍保存。
        UserConfig newC = apply(command, baseline);
        if (existing.isPresent()) {
            repository.updateById(newC);
        } else {
            repository.save(newC);
        }
        int updatedContextWindowTokens = newC.resolveContextWindow().getTokens();
        if (updatedContextWindowTokens != previousContextWindowTokens) {
            eventPublisher.publishEvent(new ContextWindowChangedEvent(updatedContextWindowTokens));
        }
        TranscriptionMode updatedTranscriptionMode = newC.resolveTranscriptionMode();
        String updatedLocalTranscriptionModelId = newC.getLocalTranscriptionModelId();
        String updatedTranscriptionLanguage = newC.getTranscriptionLanguage();
        if (updatedTranscriptionMode != previousTranscriptionMode
                || !Objects.equals(updatedLocalTranscriptionModelId, previousLocalTranscriptionModelId)
                || !Objects.equals(updatedTranscriptionLanguage, previousTranscriptionLanguage)) {
            eventPublisher.publishEvent(new TranscriptionConfigChangedEvent(
                    updatedTranscriptionMode, updatedLocalTranscriptionModelId, updatedTranscriptionLanguage));
        }
        return Result.success();
    }

    private void throwIf(boolean condition, String err) {
        if (condition) {
            throw new ClientException(err);
        }
    }

    /**
     * 校验模型可访问性。
     *
     * <p>委托 {@code ModelService.findById} 触发 model 模块自己的存在性断言，
     * 而不是在这里重写一份判断 —— 规则只能有一个真源。</p>
     */
    private void assertModelAccessible(Long modelId) {
        if (modelId == null) {
            return;
        }
        modelService.findById(modelId);
    }

    /**
     * 校验旁路模型可用：存在（findById 自带断言）、凭据齐备、且是文本模型。
     *
     * <p>不传该字段的请求不校验；显式传 {@code null} 是「取消旁路模型」，
     * 也不能因为「没有模型可查」而报错。</p>
     */
    private void assertBypassModelUsable(Long bypassModelId, boolean present) {
        if (!present || bypassModelId == null) {
            return;
        }
        ModelConfigVO bypass = modelService.findById(bypassModelId).getData();
        throwIf(bypass == null || !bypass.isCredentialConfigured(),
                "旁路模型缺少可用的 API 凭据，请先在模型页补全密钥");
        throwIf(bypass.getCapability() != ModelCapability.CHAT, "旁路模型必须选择文本模型");
    }

    /**
     * 校验语音模型可用：存在（findById 自带断言）、凭据齐备、且确实是语音模型。
     *
     * <p>不传该字段不校验；显式传 {@code null} 是「取消这一路语音能力」，不能因为「没有模型可查」而报错。</p>
     */
    private void assertAudioModelUsable(Long modelId, boolean present, String label,
                                       ModelCapability expected) {
        if (!present || modelId == null) {
            return;
        }
        ModelConfigVO audio = modelService.findById(modelId).getData();
        throwIf(audio == null || audio.getCapability() != expected,
                label + "的接口用途必须是" + describe(expected) + "，请在模型高级选项中设置接口用途");
        throwIf(!audio.isCredentialConfigured(), label + "缺少可用的 API 凭据，请先补全密钥");
    }

    private static String describe(ModelCapability capability) {
        return capability == ModelCapability.AUDIO_TRANSCRIPTION ? "语音转写" : "语音合成";
    }


    private UserConfig apply(UserConfigCommand command, UserConfig model) {
        Integer planMaxReminders = command.planMaxReminders();
        if (planMaxReminders != null)
            model.changePlanMaxReminders(planMaxReminders);

        Long modelId = command.modelId();
        if (modelId != null) model.changeModel(modelId);

        // 旁路模型：显式 null = 取消旁路模型（全部旁路功能停用），不传 = 保持原值。
        if (command.bypassModelIdPresent()) model.changeBypassModel(command.bypassModelId());
        // 旁路思考强度与旁路模型同构：显式 null = 沿用全局，不传 = 保持原值；形态校验在领域侧。
        if (command.bypassReasoningEffortPresent()) {
            model.changeBypassReasoningEffort(command.bypassReasoningEffort());
        }
        // 旁路开关：显式布尔才改，不传保持原值。
        if (command.bypassCompaction() != null) model.changeBypassFeature(BypassFeature.COMPACTION, command.bypassCompaction());
        if (command.bypassPrediction() != null) model.changeBypassFeature(BypassFeature.PREDICTION, command.bypassPrediction());
        if (command.bypassSessionNaming() != null) model.changeBypassFeature(BypassFeature.SESSION_NAMING, command.bypassSessionNaming());
        if (command.imageModelIdPresent()) model.changeImageModel(command.imageModelId());
        if (command.imageGenerationMaxCalls() != null) model.changeImageGenerationMaxCalls(command.imageGenerationMaxCalls());
        if (command.speechModelIdPresent()) model.changeSpeechModel(command.speechModelId());
        if (command.speechModePresent()) model.changeSpeechMode(command.speechMode());
        if (command.localSpeechModelIdPresent()) {
            model.changeLocalSpeechModel(command.localSpeechModelId());
        }
        if (command.transcriptionModelIdPresent()) model.changeTranscriptionModel(command.transcriptionModelId());
        if (command.transcriptionModePresent()) model.changeTranscriptionMode(command.transcriptionMode());
        if (command.localTranscriptionModelIdPresent()) {
            model.changeLocalTranscriptionModel(command.localTranscriptionModelId());
        }
        if (command.transcriptionLanguagePresent()) {
            model.changeTranscriptionLanguage(command.transcriptionLanguage());
        }
        // 流式开关与旁路模型同构：显式带上才改，不传保持原值。
        if (command.streamChatPresent()) model.changeStreamChat(command.streamChat());
        // 委派开关只需要「改/不改」两态：显式传值即改，不传保持原值。
        if (command.subAgentMode() != null) model.changeSubAgentMode(command.subAgentMode());
        // 全局技能清单开关同委派开关：显式布尔才改，不传保持原值。
        if (command.loadGlobalSkills() != null) model.changeLoadGlobalSkills(command.loadGlobalSkills());
        if (command.browserUaSanitization() != null) model.changeBrowserUaSanitization(command.browserUaSanitization());
        // 桌面宿主行为：显式布尔才改，不传保持原值。
        if (command.keepAwake() != null) model.changeKeepAwake(command.keepAwake());
        if (command.hideOnClose() != null) model.changeHideOnClose(command.hideOnClose());
        if (command.browserSettings() != null) model.changeBrowserSettings(command.browserSettings());
        // 收藏列表整表覆盖：不传保持原值，空数组即清空。
        if (command.collectUrls() != null) model.changeCollectUrls(command.collectUrls());
        // 统计偏好局部补丁：仅非 null 字段生效，非法取值由领域方法抛 ClientException。
        if (command.profileStats() != null) model.changeProfileStats(command.profileStats());
        if (command.autoMemoryDistill() != null) model.changeBypassFeature(BypassFeature.MEMORY_DISTILL, command.autoMemoryDistill());
        if (command.pluginPrefsJsonPresent()) model.changePluginPrefsJson(command.pluginPrefsJson());
        // 工作树根目录与字号同构：显式 null/空串 = 回到缺省，不传 = 保持原值；路径校验在领域侧。
        if (command.gitWorktreePathPresent()) {
            applyGuarded(() -> model.changeGitWorktreePath(command.gitWorktreePath()));
        }
        // 重试参数不传即保持原值：越界由领域方法抛 ClientException，入口不重复一份区间判断。
        if (command.modelMaxRetries() != null) model.changeModelMaxRetries(command.modelMaxRetries());
        if (command.modelMaxRetryDelayMs() != null) model.changeModelMaxRetryDelayMs(command.modelMaxRetryDelayMs());

        String workspaceType = command.workspaceType();
        if (workspaceType != null) {
            WorkspaceType nextType = WorkspaceType.fromCode(workspaceType);
            model.changeWorkspace(new UserConfig.WorkSpaceConfig(nextType));
        }

        Integer maxTokens = command.maxTokens();
        if (maxTokens != null)
            model.changeMaxTokens(maxTokens);

        String reasoningEffort = command.reasoningEffort();
        if (reasoningEffort != null)
            applyGuarded(() -> model.changeReasoningEffort(reasoningEffort));

        String renderTheme = command.renderTheme();
        if (renderTheme != null)
            model.changeRenderTheme(renderTheme);

        // 字号与旁路模型同构：显式 null = 回到未设置（默认档位），不传 = 保持原值。
        if (command.fontScalePresent()) model.changeFontScale(command.fontScale());
        // 上下文窗口档位只需「改/不改」两态：传值即改（空串回到默认 256K），不传保持原值。
        if (command.contextWindow() != null) {
            applyGuarded(() -> model.changeContextWindow(command.contextWindow()));
        }

        // 目录类字段的顺序不能反：先把现有内容搬到新目录（搬失败即抛错、配置保持原样），
        // 再记新位置。反过来的话，一旦搬迁失败，配置已经指向一个空目录，用户看到的是「数据没了」。
        String requestedDataDir = command.dataDir();
        if (requestedDataDir != null) {
            String targetDataDir = normalizeDirectory(requestedDataDir, "数据存储目录");
            directoryMigrator.migrateDataDir(effectiveDataDir(model), targetDataDir);
            model.changeDataDir(targetDataDir);
            log.info("数据存储目录已改为: dir={}", targetDataDir);
        }

        String requestedSkillDir = command.skillDir();
        if (requestedSkillDir != null) {
            String targetSkillDir = normalizeDirectory(requestedSkillDir, "技能目录");
            directoryMigrator.migrateSkillDir(effectiveSkillDir(), targetSkillDir);
            model.changeSkillDir(targetSkillDir);
            log.info("技能目录已改为: dir={}", targetSkillDir);
        }

        Integer teamSize = command.teamSize();
        if (teamSize != null) {
            throwIf(teamSize < UserConfig.MIN_TEAM_SIZE || teamSize > UserConfig.MAX_TEAM_SIZE,
                    "团队规模上限必须在 " + UserConfig.MIN_TEAM_SIZE + "~" + UserConfig.MAX_TEAM_SIZE + " 之间");
            model.changeTeamSize(teamSize);
        }

        // 项目 wiki 容量的区间校验只留在领域方法里：这里翻译异常，不复制一份区间判断。
        if (command.wikiMaxEntries() != null) {
            applyGuarded(() -> model.changeWikiMaxEntries(command.wikiMaxEntries()));
        }
        if (command.wikiMaxTokens() != null) {
            applyGuarded(() -> model.changeWikiMaxTokens(command.wikiMaxTokens()));
        }

        return model;
    }

    /** 领域校验抛 {@link IllegalArgumentException}，入口统一翻译成前端可直接展示的 {@link ClientException}。 */
    private void applyGuarded(Runnable mutation) {
        try {
            mutation.run();
        } catch (IllegalArgumentException invalid) {
            throw new ClientException(invalid.getMessage());
        }
    }

    /** 目录类入参的统一校验：说清哪里不对，别让它变成落库时的列宽截断。 */
    private String normalizeDirectory(String raw, String label) {
        String trimmed = raw == null ? null : raw.trim();
        throwIf(trimmed == null || trimmed.isEmpty(), label + "不能为空");
        throwIf(trimmed.length() > UserConfig.MAX_DIRECTORY_LENGTH,
                label + "长度不能超过 " + UserConfig.MAX_DIRECTORY_LENGTH);
        return trimmed;
    }

    /** 当前生效的数据目录：设置行写了就用它，没写就是本进程实际打开的目录。 */
    private String effectiveDataDir(UserConfig model) {
        return model.getDataDir() == null ? activeDataDir : model.getDataDir();
    }

    /** 当前生效的技能目录；未启用 Skill 时为 null，由搬迁方按「无内容可搬」处理。 */
    private String effectiveSkillDir() {
        return settingsProvider.current().map(SettingsView::skillDir).orElse(null);
    }

    private UserConfigVO toVO(UserConfig model, SettingsView settings) {
        UserConfig.WorkSpaceConfig workSpaceConfig = model.getWorkSpaceConfig();
        String dataDir = effectiveDataDir(model);
        return UserConfigVO.builder()
                .id(model.getId())
                .modelId(model.getModelId())
                .type(workSpaceConfig == null ? null : workSpaceConfig.type())
                .planMaxReminders(model.getPlanMaxReminders())
                .maxTokens(model.getMaxTokens())
                .reasoningEffort(model.getReasoningEffort())
                .renderTheme(model.getRenderTheme() == null ? null : model.getRenderTheme().toString())
                // 未设置按默认档位输出：前端不必为「老库无值」再写一份默认值。
                .fontScale(model.resolveFontScale().name())
                .contextWindow(model.resolveContextWindow().getValue())
                .dataDir(dataDir)
                .skillDir(settings == null ? null : settings.skillDir())
                .loadGlobalSkills(model.resolveLoadGlobalSkills())
                .teamSize(settings == null ? null : settings.teamSize())
                .wikiMaxEntries(settings == null ? null : settings.wikiMaxEntries())
                .wikiMaxTokens(settings == null ? null : settings.wikiMaxTokens())
                .bypassModelId(model.getBypassModelId())
                .bypassReasoningEffort(model.getBypassReasoningEffort())
                .bypassCompaction(model.resolveBypassEnabled(BypassFeature.COMPACTION))
                .bypassPrediction(model.resolveBypassEnabled(BypassFeature.PREDICTION))
                .bypassSessionNaming(model.resolveBypassEnabled(BypassFeature.SESSION_NAMING))
                .imageModelId(model.getImageModelId())
                .imageGenerationMaxCalls(model.resolveImageGenerationMaxCalls())
                .speechModelId(model.getSpeechModelId())
                .speechMode(model.resolveSpeechMode().name())
                .localSpeechModelId(model.getLocalSpeechModelId())
                .transcriptionModelId(model.getTranscriptionModelId())
                .transcriptionMode(model.resolveTranscriptionMode().name())
                .localTranscriptionModelId(model.getLocalTranscriptionModelId())
                .transcriptionLanguage(model.getTranscriptionLanguage())
                .streamChat(model.resolveStreamChat())
                .subAgentMode(model.resolveSubAgentMode())
                .keepAwake(model.resolveKeepAwake())
                .hideOnClose(model.resolveHideOnClose())
                .browserUaSanitization(model.resolveBrowserUaSanitization())
                .browserSettings(model.resolveBrowserSettings())
                .collectUrls(model.resolveCollectUrls())
                .profileStats(model.resolveProfileStats())
                .autoMemoryDistill(model.resolveBypassEnabled(BypassFeature.MEMORY_DISTILL))
                .modelMaxRetries(model.resolveModelMaxRetries())
                .modelMaxRetryDelayMs(model.resolveModelMaxRetryDelayMs())
                .pluginPrefsJson(model.getPluginPrefsJson())
                .gitWorktreePath(settings == null
                        ? UserConfig.DEFAULT_GIT_WORKTREE_PATH : settings.gitWorktreePath())
                .dataDirRestartRequired(isDataDirRestartRequired(dataDir))
                .build();
    }

    /** 生效目录 ≠ 本进程打开的目录 ⇒ 库文件还在旧目录上写，必须重启才切得过去。 */
    private boolean isDataDirRestartRequired(String dataDir) {
        return !normalizePath(dataDir).equals(normalizePath(activeDataDir));
    }

    private Path normalizePath(String directory) {
        return Path.of(directory.trim()).toAbsolutePath().normalize();
    }


}
