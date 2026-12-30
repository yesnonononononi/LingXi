package com.summit.lx.git.application.service;

import com.summit.lx.git.application.vo.GitRuntimeVO;
import com.summit.lx.git.domain.model.GitRuntimeManifest;
import com.summit.lx.git.infrastructure.catalog.ClasspathGitRuntimeCatalog;
import com.summit.lx.git.infrastructure.process.HostGitProbe;
import com.summit.lx.git.infrastructure.runtime.GitRuntimeManager;
import com.summit.lx.shared.artifact.InstallState;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * Git 运行时套件的应用服务：组装「宿主探测 + 运行时状态」视图，并提供下载/取消/卸载入口。
 */
@Service
@RequiredArgsConstructor
public class GitRuntimeService {

    private final ClasspathGitRuntimeCatalog catalog;
    private final GitRuntimeManager runtimeManager;
    private final HostGitProbe hostGitProbe;

    /** 读取宿主 git 探测结果与当前平台的套件状态。 */
    public GitRuntimeVO overview() {
        HostGitProbe.HostGit host = hostGitProbe.probe();
        String platform = catalog.currentPlatformId();
        GitRuntimeManifest.PlatformSpec spec = catalog.runtimeForCurrentPlatform().orElse(null);
        String unavailableReason = spec == null
                ? "当前平台暂未提供 Git 运行时: " + platform
                : (spec.artifacts() == null ? "清单缺少运行时制品信息" : spec.artifacts().unavailableReason());
        InstallState state = runtimeManager.state();

        return GitRuntimeVO.builder()
                .version(catalog.manifest().version())
                .platform(platform)
                .hostAvailable(host.available())
                .hostVersion(host.version())
                .hostReason(host.reason())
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

    /** 启动套件下载；已安装或下载中为幂等无操作。 */
    public GitRuntimeVO startDownload() {
        runtimeManager.startDownload();
        return overview();
    }

    /** 取消进行中的运行时下载。 */
    public GitRuntimeVO cancelDownload() {
        runtimeManager.cancelDownload();
        return overview();
    }

    /** 卸载运行时套件产物。 */
    public GitRuntimeVO uninstall() {
        runtimeManager.uninstall();
        return overview();
    }
}
