package com.summit.lx.git.infrastructure.runtime;

import com.summit.lx.git.domain.model.GitRuntimeManifest;
import com.summit.lx.git.infrastructure.catalog.ClasspathGitRuntimeCatalog;
import com.summit.lx.shared.artifact.ArtifactDownloader;
import com.summit.lx.shared.artifact.ArtifactInstallManager;
import com.summit.lx.shared.artifact.ArtifactTarget;
import com.summit.lx.shared.artifact.InstallState;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.storage.DataDirectoryRoot;
import com.summit.lx.shared.storage.StorageLayout;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.List;

/**
 * Git 运行时套件的装卸入口。
 *
 * <p>状态机（任务态、取消、幂等、卸载、清理）由共享的 {@link ArtifactInstallManager} 承担，
 * 这里只声明目标与文案。落盘目录是 {@code git-runtime/git/}，状态完全由「磁盘实物 + 内存下载任务」
 * 推导，不落库、不维护第二份真源。</p>
 */
@Component
public class GitRuntimeManager {

    /** 套件在 {@code git-runtime/} 下的目录名，同时也是下载目标的 targetId。 */
    public static final String RUNTIME_DIR_NAME = "git";

    private static final String DISPLAY_NAME = "Git 运行时";

    private final ClasspathGitRuntimeCatalog catalog;
    private final ArtifactInstallManager installManager;

    public GitRuntimeManager(
            ClasspathGitRuntimeCatalog catalog,
            ArtifactDownloader downloader,
            @Value("${lingxi.data.dir}") String dataDir) {
        this.catalog = catalog;
        this.installManager = ArtifactInstallManager.builder()
                .downloader(downloader)
                .catalog(this::targets)
                .rootDir(StorageLayout.of(dataDir).root(DataDirectoryRoot.GIT_RUNTIME))
                .label("git-runtime")
                .build();
    }

    /** 启动就绪后异步清理无主 {@code .part} / {@code .tmp} 临时产物。 */
    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        Thread.ofVirtual().name("git-runtime-cleanup").start(this::cleanupOrphans);
    }

    /** 清理无主 {@code .part} / {@code .tmp} 临时产物。 */
    public void cleanupOrphans() {
        installManager.cleanupOrphans();
    }

    /** 停机时取消在途下载并释放线程池。 */
    @PreDestroy
    public void shutdown() {
        installManager.shutdown();
    }

    /** 套件落盘目录 {@code git-runtime/git/}。 */
    public Path runtimeDir() {
        return installManager.targetDir(RUNTIME_DIR_NAME);
    }

    /** 仅凭磁盘实物判断套件必备文件是否齐全。 */
    public boolean isInstalled() {
        return installManager.isInstalled(target());
    }

    /** 读取运行时状态快照。 */
    public InstallState state() {
        return installManager.state(target());
    }

    /** 启动套件下载；已安装或下载中为幂等无操作。 */
    public void startDownload() {
        installManager.start(requireTarget(), null);
    }

    /** 取消进行中的下载。 */
    public void cancelDownload() {
        installManager.cancel(RUNTIME_DIR_NAME);
    }

    /** 卸载套件产物；下载中拒绝卸载。 */
    public void uninstall() {
        installManager.uninstall(RUNTIME_DIR_NAME, DISPLAY_NAME);
    }

    /** 当前平台的套件目标；清单条目缺失时为制品缺失形态，状态自然落到未安装。 */
    private List<ArtifactTarget> targets() {
        GitRuntimeManifest.PlatformSpec spec = catalog.runtimeForCurrentPlatform().orElse(null);
        return List.of(new ArtifactTarget(RUNTIME_DIR_NAME, DISPLAY_NAME,
                spec == null ? null : spec.artifacts(), spec == null ? null : spec.sizeBytes()));
    }

    private ArtifactTarget target() {
        return targets().get(0);
    }

    /** 当前平台必须具备清单条目，否则无从下载。 */
    private ArtifactTarget requireTarget() {
        return catalog.runtimeForCurrentPlatform()
                .map(spec -> new ArtifactTarget(RUNTIME_DIR_NAME, DISPLAY_NAME, spec.artifacts(), spec.sizeBytes()))
                .orElseThrow(() -> new ClientException("当前平台暂未提供 Git 运行时: " + catalog.currentPlatformId()));
    }
}
