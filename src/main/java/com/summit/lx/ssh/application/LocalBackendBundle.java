package com.summit.lx.ssh.application;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.lx.shared.platform.PlatformId;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * 本机随包的后端运行产物（{@code resources/backend}）：远端部署的 app 层与（同平台时的）runtime 层源头。
 *
 * <p>清单里的 {@code appSha256} 与 {@code runtimeSha256} 是分层的判据：远端清单里记着它现在装的是哪一份，
 * 对得上就不必再传。</p>
 */
public record LocalBackendBundle(Path stageDir, Manifest manifest) {

    public static final String MANIFEST_NAME = "manifest.json";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final List<String> CANDIDATES =
            List.of("resources/backend", "backend", ".", "frontend/build/backend/" + PlatformId.currentId());

    /**
     * bundle 清单。
     *
     * @param schemaVersion   清单格式版本
     * @param version         应用版本
     * @param protocolVersion 接入协议版本
     * @param platform        生成这份运行时的平台键
     * @param appSha256       平台无关 app 层的指纹（fat jar 的摘要）
     * @param runtimeSha256   平台相关 runtime 层的指纹
     * @param hasRuntime      是否带 jlink 精简 JRE
     * @param hasAppcds       是否带 AppCDS 归档
     * @param jvmArgs         启动参数
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Manifest(int schemaVersion, String version, int protocolVersion, String platform,
                           String appSha256, String runtimeSha256, boolean hasRuntime, boolean hasAppcds,
                           List<String> jvmArgs) {
    }

    public Path appDir() {
        return stageDir.resolve("app");
    }

    public Path runtimeDir() {
        return stageDir.resolve("runtime");
    }

    /** 远端要写的清单：把「目标平台与实际装了什么运行时」记清楚，下次比对才不会误判已对齐。 */
    public Manifest installedManifest(String targetPlatform, boolean runtimeInstalled) {
        return new Manifest(manifest.schemaVersion(), manifest.version(), manifest.protocolVersion(),
                targetPlatform, manifest.appSha256(), runtimeInstalled ? manifest.runtimeSha256() : null,
                runtimeInstalled, false, manifest.jvmArgs());
    }

    /**
     * 在桌面安装目录里找随包后端产物；开发态直跑（没有 resources/backend）时返回 {@code null}。
     *
     * @param applicationDirectory {@code lingxi.sandbox.application-directory}，即安装目录或仓库根
     */
    public static LocalBackendBundle locate(Path applicationDirectory) {
        if (applicationDirectory == null) {
            return null;
        }
        Path root = applicationDirectory.toAbsolutePath().normalize();
        for (String candidate : CANDIDATES) {
            Path stageDir = root.resolve(candidate).normalize();
            Path manifestFile = stageDir.resolve(MANIFEST_NAME);
            if (!Files.isRegularFile(manifestFile) || !Files.isDirectory(stageDir.resolve("app"))) {
                continue;
            }
            try {
                Manifest manifest = JSON.readValue(Files.readAllBytes(manifestFile), Manifest.class);
                if (manifest.platform() != null && manifest.appSha256() != null && manifest.jvmArgs() != null) {
                    return new LocalBackendBundle(stageDir, manifest);
                }
            } catch (IOException ignored) {
                // 清单坏了等同于没有可用产物：继续试下一个候选目录
            }
        }
        return null;
    }
}
