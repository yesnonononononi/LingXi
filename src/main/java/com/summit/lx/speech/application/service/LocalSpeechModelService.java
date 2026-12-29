package com.summit.lx.speech.application.service;

import com.summit.lx.shared.artifact.InstallState;
import com.summit.lx.shared.artifact.InstallStatus;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.model.TranscriptionMode;
import com.summit.lx.speech.application.vo.LocalSpeechModelVO;
import com.summit.lx.speech.application.vo.LocalSpeechOverviewVO;
import com.summit.lx.speech.application.vo.LocalSpeechRuntimeVO;
import com.summit.lx.speech.domain.model.SpeechCapability;
import com.summit.lx.speech.domain.model.SpeechModelManifest;
import com.summit.lx.speech.infrastructure.catalog.ClasspathSpeechModelCatalog;
import com.summit.lx.speech.infrastructure.download.LocalSpeechModelManager;
import com.summit.lx.user_configs.application.command.UserConfigCommand;
import com.summit.lx.user_configs.application.service.SettingsProvider;
import com.summit.lx.user_configs.application.service.UserConfigService;
import com.summit.lx.user_configs.application.vo.SettingsView;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Objects;

/**
 * 本地语音模型与运行时管理应用服务。
 */
@Service
@RequiredArgsConstructor
public class LocalSpeechModelService {

    private final ClasspathSpeechModelCatalog catalog;
    private final LocalSpeechModelManager modelManager;
    private final SettingsProvider settingsProvider;
    private final UserConfigService userConfigService;

    /** 返回当前配置、运行时状态与全部本地模型的实时状态列表。 */
    public LocalSpeechOverviewVO overview() {
        SettingsView settings = settingsProvider.current().orElse(null);
        TranscriptionMode mode = settings == null ? TranscriptionMode.DEFAULT : settings.transcriptionMode();
        String localModelId = settings == null ? null : settings.localTranscriptionModelId();
        String language = settings == null ? null : settings.transcriptionLanguage();

        LocalSpeechRuntimeVO runtime = buildRuntimeVO();
        List<LocalSpeechModelVO> models = catalog.models().stream().map(this::buildModelVO).toList();
        return new LocalSpeechOverviewVO(mode.name(), localModelId, language, catalog.currentPlatformId(), runtime, models);
    }

    /** 发起模型下载；运行时是独立生命周期，这里不顺带装。下载中重入幂等。 */
    public LocalSpeechOverviewVO startDownload(String modelId) {
        modelManager.startDownload(modelId, () -> autoActivateIfUnset(modelId));
        return overview();
    }

    /** 安装当前平台的推理运行时（与模型无关，装好之后所有本地模型共用）。 */
    public LocalSpeechOverviewVO installRuntime() {
        modelManager.startRuntimeDownload();
        return overview();
    }

    /** 取消进行中的推理运行时下载。 */
    public LocalSpeechOverviewVO cancelRuntimeDownload() {
        modelManager.cancelRuntimeDownload();
        return overview();
    }

    /** 卸载推理运行时；已装模型不受影响。 */
    public LocalSpeechOverviewVO uninstallRuntime() {
        modelManager.uninstallRuntime();
        return overview();
    }

    /** 取消进行中的模型下载。 */
    public LocalSpeechOverviewVO cancelDownload(String modelId) {
        assertModelExists(modelId);
        modelManager.cancelDownload(modelId);
        return overview();
    }

    /** 删除已安装模型；若该模型为当前激活项，先清空配置再删盘。 */
    public LocalSpeechOverviewVO deleteModel(String modelId) {
        assertModelExists(modelId);
        InstallState state = modelManager.modelState(catalog.findModel(modelId).orElseThrow());
        if (state.status() == InstallStatus.DOWNLOADING) {
            throw new ClientException("模型正在下载中，请先取消下载");
        }
        SettingsView settings = settingsProvider.current().orElse(null);
        if (settings != null) {
            boolean clearTranscription = Objects.equals(settings.localTranscriptionModelId(), modelId);
            boolean clearSpeech = Objects.equals(settings.localSpeechModelId(), modelId);
            if (clearTranscription || clearSpeech) {
                UserConfigCommand.UserConfigCommandBuilder builder = UserConfigCommand.builder();
                if (clearTranscription) {
                    builder.localTranscriptionModelId(null).localTranscriptionModelIdPresent(true);
                }
                if (clearSpeech) {
                    builder.localSpeechModelId(null).localSpeechModelIdPresent(true);
                }
                userConfigService.update(builder.build());
            }
        }
        modelManager.deleteModel(modelId);
        return overview();
    }

    private void autoActivateIfUnset(String modelId) {
        SettingsView settings = settingsProvider.current().orElse(null);
        SpeechModelManifest.ModelSpec model = catalog.findModel(modelId).orElse(null);
        if (settings == null || model == null || model.capability() == null) {
            return;
        }
        if (model.capability() == SpeechCapability.ASR && settings.localTranscriptionModelId() == null) {
            userConfigService.update(UserConfigCommand.builder()
                    .localTranscriptionModelId(modelId)
                    .localTranscriptionModelIdPresent(true)
                    .build());
        } else if (model.capability() == SpeechCapability.TTS && settings.localSpeechModelId() == null) {
            userConfigService.update(UserConfigCommand.builder()
                    .localSpeechModelId(modelId)
                    .localSpeechModelIdPresent(true)
                    .build());
        }
    }

    private void assertModelExists(String modelId) {
        if (catalog.findModel(modelId).isEmpty()) {
            throw new ClientException("未找到本地语音模型: " + modelId);
        }
    }

    private LocalSpeechRuntimeVO buildRuntimeVO() {
        String platform = catalog.currentPlatformId();
        String version = catalog.manifest().runtime() == null ? null : catalog.manifest().runtime().version();
        SpeechModelManifest.PlatformRuntimeSpec spec = catalog.runtimeForCurrentPlatform().orElse(null);
        String unavailableReason = spec == null
                ? "当前平台暂未提供本地推理运行时: " + platform
                : (spec.artifacts() == null ? "清单缺少运行时制品信息" : spec.artifacts().unavailableReason());
        InstallState state = modelManager.runtimeState();

        return LocalSpeechRuntimeVO.builder()
                .version(version)
                .platform(platform)
                .status(state.status())
                .percent(state.percent())
                .downloadedBytes(state.downloadedBytes())
                .totalBytes(state.totalBytes())
                .diskBytes(state.diskBytes())
                .expectedSizeBytes(spec == null ? null : spec.sizeBytes())
                .downloadable(unavailableReason == null)
                .unavailableReason(unavailableReason)
                .error(state.error())
                .build();
    }

    private LocalSpeechModelVO buildModelVO(SpeechModelManifest.ModelSpec model) {
        String unavailableReason = model.artifacts() == null
                ? "清单缺少模型制品信息" : model.artifacts().unavailableReason();
        InstallState state = modelManager.modelState(model);
        return LocalSpeechModelVO.builder()
                .id(model.id())
                .name(model.name())
                .description(model.description())
                .engineType(model.engineType())
                .capability(model.capability())
                .sizeBytes(model.sizeBytes())
                .recommendedFor(model.recommendedFor())
                .qualityByLang(model.qualityByLang())
                .status(state.status())
                .percent(state.percent())
                .downloadedBytes(state.downloadedBytes())
                .totalBytes(state.totalBytes())
                .diskBytes(state.diskBytes())
                .error(state.error())
                .downloadable(unavailableReason == null)
                .unavailableReason(unavailableReason)
                .build();
    }
}
