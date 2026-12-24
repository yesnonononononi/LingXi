package com.summit.lx.ssh.application;

import java.util.List;

/**
 * 已解析完成、可直接部署到远端的一套后端运行产物。
 *
 * @param version         产物版本号
 * @param protocolVersion 接入协议版本
 * @param jvmArgs         启动参数（来自本机清单，或纯 Release 路径下的内置默认参数）
 * @param appLayer        平台无关的 {@code app/} 层（必选）
 * @param runtimeLayer    平台相关的 {@code runtime/} 层；为 {@code null} 时使用远端系统 Java 21+
 */
public record ResolvedBundle(String version, int protocolVersion, List<String> jvmArgs,
                             BundleLayerSource appLayer, BundleLayerSource runtimeLayer) {

    /** 构造写入远端的 {@code manifest.json}，如实记录目标平台与是否使用随包运行时。 */
    public LocalBackendBundle.Manifest installedManifest(String targetPlatform) {
        boolean hasRuntime = runtimeLayer != null;
        return new LocalBackendBundle.Manifest(1, version, protocolVersion, targetPlatform,
                appLayer.sha256(), hasRuntime ? runtimeLayer.sha256() : null,
                hasRuntime, false, jvmArgs);
    }
}
