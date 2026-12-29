package com.summit.lx.cli.application.service;

import com.summit.lx.cli.application.vo.NodeRuntimeVO;
import com.summit.lx.cli.domain.model.NodeRuntimeManifest;
import com.summit.lx.cli.infrastructure.catalog.ClasspathNodeRuntimeCatalog;
import com.summit.lx.cli.infrastructure.runtime.HostNodeProbe;
import com.summit.lx.cli.infrastructure.runtime.NodeRuntimeManager;
import com.summit.lx.shared.artifact.InstallState;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * lx CLI 前置 Node 依赖的应用服务：组装「宿主探测 + 运行时状态」视图，并提供下载/取消/卸载入口。
 */
@Service
@RequiredArgsConstructor
public class NodeRuntimeService {

    private final ClasspathNodeRuntimeCatalog catalog;
    private final NodeRuntimeManager runtimeManager;
    private final HostNodeProbe hostNodeProbe;

    /** 读取宿主 node 探测结果与运行时状态。 */
    public NodeRuntimeVO overview() {
        HostNodeProbe.HostNode host = hostNodeProbe.probe();
        String platform = catalog.currentPlatformId();
        NodeRuntimeManifest.PlatformSpec spec = catalog.runtimeForCurrentPlatform().orElse(null);
        String unavailableReason = spec == null
                ? "当前平台暂未提供 Node 运行时: " + platform
                : (spec.artifacts() == null ? "清单缺少运行时制品信息" : spec.artifacts().unavailableReason());
        InstallState state = runtimeManager.state();

        return NodeRuntimeVO.builder()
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

    /** 启动运行时下载；已安装或下载中为幂等无操作。 */
    public NodeRuntimeVO startDownload() {
        runtimeManager.startDownload();
        return overview();
    }

    /** 取消进行中的运行时下载。 */
    public NodeRuntimeVO cancelDownload() {
        runtimeManager.cancelDownload();
        return overview();
    }

    /** 卸载运行时；宿主 node 不受影响。 */
    public NodeRuntimeVO uninstall() {
        runtimeManager.uninstall();
        return overview();
    }
}
