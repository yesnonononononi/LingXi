package com.summit.lx.speech.infrastructure.download;

import com.summit.lx.shared.artifact.ArtifactDownloader;
import com.summit.lx.shared.artifact.ArtifactInstallManager;
import com.summit.lx.shared.artifact.ArtifactTarget;
import com.summit.lx.shared.artifact.InstallState;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.storage.DataDirectoryRoot;
import com.summit.lx.shared.storage.StorageLayout;
import com.summit.lx.speech.domain.model.SpeechModelManifest;
import com.summit.lx.speech.infrastructure.catalog.ClasspathSpeechModelCatalog;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 本地语音模型与推理运行时的装卸入口。
 *
 * <p>状态机（任务态、取消、幂等、卸载、清理与 prune）由共享的 {@link ArtifactInstallManager} 承担，
 * 这里只声明目标与安装后钩子。</p>
 *
 * <p>推理运行时与模型是两条独立生命周期：装哪个模型都不顺带装运行时，
 * 运行时由 {@link #startRuntimeDownload()} / {@link #uninstallRuntime()} 单独装卸，
 * 装好之后所有本地模型共用同一份。</p>
 */
@Component
public class LocalSpeechModelManager {

    /** 运行时在 {@code speech-models/} 下的固定目录名。 */
    public static final String RUNTIME_DIR_NAME = "_runtime";

    private static final String RUNTIME_DISPLAY_NAME = "本地推理运行时";

    private final ClasspathSpeechModelCatalog catalog;
    private final ArtifactInstallManager installManager;

    public LocalSpeechModelManager(
            ClasspathSpeechModelCatalog catalog,
            ArtifactDownloader downloader,
            @Value("${lingxi.data.dir}") String dataDir) {
        this.catalog = catalog;
        this.installManager = ArtifactInstallManager.builder()
                .downloader(downloader)
                .catalog(this::targets)
                .rootDir(StorageLayout.of(dataDir).root(DataDirectoryRoot.SPEECH_MODELS))
                .label("speech-model")
                .build();
    }

    /** 应用启动就绪后异步清理无主临时产物并裁剪旧目录。 */
    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        Thread.ofVirtual().name("speech-model-cleanup").start(this::cleanupOrphans);
    }

    /** 清理无主 {@code .part} / {@code .tmp} 临时产物，并按清单的 prune 剔除已装目录里的无用大文件。 */
    public void cleanupOrphans() {
        installManager.cleanupOrphans();
    }

    /** 停机时取消所有在途下载并释放线程池。 */
    @PreDestroy
    public void shutdown() {
        installManager.shutdown();
    }

    /** {@code speech-models/} 根目录路径。 */
    public Path rootDir() {
        return installManager.rootDir();
    }

    /** 指定模型的落盘目录路径。 */
    public Path modelDir(String modelId) {
        return installManager.targetDir(modelId);
    }

    /** 运行时落盘目录路径。 */
    public Path runtimeDir() {
        return installManager.targetDir(RUNTIME_DIR_NAME);
    }

    /** 仅凭磁盘实物判断模型必备文件是否齐全。 */
    public boolean isModelInstalled(String modelId) {
        return catalog.findModel(modelId)
                .map(model -> installManager.isInstalled(modelTarget(model)))
                .orElse(false);
    }

    /** 仅凭磁盘实物判断当前平台运行时必备文件是否齐全。 */
    public boolean isRuntimeInstalled() {
        return installManager.isInstalled(runtimeTarget());
    }

    /** 读取模型当前状态快照。 */
    public InstallState modelState(SpeechModelManifest.ModelSpec model) {
        return installManager.state(modelTarget(model));
    }

    /** 读取当前平台运行时状态快照。 */
    public InstallState runtimeState() {
        return installManager.state(runtimeTarget());
    }

    /**
     * 启动模型下载；不牵动推理运行时 —— 运行时缺失时模型照样能下，识别前再单独装运行时。
     *
     * <p>下载中重入为幂等无操作；模型已安装时直接返回。</p>
     */
    public void startDownload(String modelId, Runnable onModelInstalled) {
        SpeechModelManifest.ModelSpec model = catalog.findModel(modelId)
                .orElseThrow(() -> new ClientException("未找到本地语音模型: " + modelId));
        installManager.start(modelTarget(model), onModelInstalled);
    }

    /** 取消指定模型的下载任务。 */
    public void cancelDownload(String modelId) {
        installManager.cancel(modelId);
    }

    /** 启动当前平台推理运行时的下载；已安装或下载中为幂等无操作。 */
    public void startRuntimeDownload() {
        SpeechModelManifest.PlatformRuntimeSpec spec = catalog.runtimeForCurrentPlatform()
                .orElseThrow(() -> new ClientException("当前平台暂未提供本地推理运行时: " + catalog.currentPlatformId()));
        installManager.start(new ArtifactTarget(RUNTIME_DIR_NAME, RUNTIME_DISPLAY_NAME,
                spec.artifacts(), spec.sizeBytes()), null);
    }

    /** 取消进行中的运行时下载。 */
    public void cancelRuntimeDownload() {
        installManager.cancel(RUNTIME_DIR_NAME);
    }

    /** 卸载当前平台的推理运行时；模型文件不受影响。下载中拒绝卸载。 */
    public void uninstallRuntime() {
        installManager.uninstall(RUNTIME_DIR_NAME, RUNTIME_DISPLAY_NAME);
    }

    /** 删除已安装模型目录及关联临时文件。 */
    public void deleteModel(String modelId) {
        String displayName = catalog.findModel(modelId)
                .map(SpeechModelManifest.ModelSpec::name)
                .orElse(modelId);
        installManager.uninstall(modelId, displayName);
    }

    /** 清单声明的全部目标：模型 + 当前平台运行时。 */
    private List<ArtifactTarget> targets() {
        List<ArtifactTarget> targets = new ArrayList<>();
        for (SpeechModelManifest.ModelSpec model : catalog.models()) {
            targets.add(modelTarget(model));
        }
        targets.add(runtimeTarget());
        return List.copyOf(targets);
    }

    private static ArtifactTarget modelTarget(SpeechModelManifest.ModelSpec model) {
        return new ArtifactTarget(model.id(), model.name(), model.artifacts(), model.sizeBytes());
    }

    /** 当前平台运行时目标；平台未覆盖时为制品缺失形态，状态自然落到未安装。 */
    private ArtifactTarget runtimeTarget() {
        return catalog.runtimeForCurrentPlatform()
                .map(spec -> new ArtifactTarget(RUNTIME_DIR_NAME, RUNTIME_DISPLAY_NAME,
                        spec.artifacts(), spec.sizeBytes()))
                .orElse(new ArtifactTarget(RUNTIME_DIR_NAME, RUNTIME_DISPLAY_NAME, null, null));
    }
}
