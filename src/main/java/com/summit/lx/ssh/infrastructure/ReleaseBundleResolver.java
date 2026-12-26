package com.summit.lx.ssh.infrastructure;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.lx.shared.build.AppBuildInfo;
import com.summit.lx.ssh.application.BundleLayerSource;
import com.summit.lx.ssh.application.LocalBackendBundle;
import com.summit.lx.ssh.application.RemotePlatformProbe;
import com.summit.lx.ssh.application.ResolvedBundle;
import com.summit.lx.ssh.application.port.BackendBundleResolver;
import com.summit.lx.ssh.domain.model.RemoteDeployFailureCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * 后端产物分层解析器：按「本机随包 → 本地验签缓存 → GitHub Release 验签下载 → 远端系统 Java 21+ 退化」顺序解析。
 *
 * <p>安全边界（fail-closed）：签名错误、清单版本/协议不符或包 SHA-256 校验失败一律立即抛
 * {@link RemoteDeployFailureCode#BUNDLE_VERIFY_FAILED}，绝不静默降级。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ReleaseBundleResolver implements BackendBundleResolver {

    private static final String MANIFEST_FILE = "bundles-manifest.json";
    private static final String SIGNATURE_FILE = "bundles-manifest.sig";
    private static final int SUPPORTED_SCHEMA_VERSION = 1;
    private static final Duration MANIFEST_TIMEOUT = Duration.ofSeconds(30);
    private static final Duration ARCHIVE_TIMEOUT = Duration.ofMinutes(10);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final List<String> DEFAULT_JVM_ARGS = List.of(
            "-Dfile.encoding=UTF-8",
            "-Duser.language=zh",
            "-Duser.country=CN",
            "-Xms32m",
            "-Xmx768m",
            "-Xss512k",
            "-XX:MaxMetaspaceSize=192m",
            "-XX:ReservedCodeCacheSize=48m",
            "-XX:+UseG1GC",
            "-XX:ParallelGCThreads=2",
            "-XX:ConcGCThreads=1",
            "-XX:G1PeriodicGCInterval=30000",
            "-XX:MinHeapFreeRatio=10",
            "-XX:MaxHeapFreeRatio=40",
            "-XX:TieredStopAtLevel=1",
            "-Dreactor.schedulers.defaultPoolSize=2"
    );

    private final BundleSignatureVerifier verifier;
    private final BundleCacheStore cache;
    private final BundleReleaseHttpClient httpClient;

    @JsonIgnoreProperties(ignoreUnknown = true)
    record BundlesManifest(int schemaVersion, String version, int protocolVersion,
                           AppAsset app, List<RuntimeAsset> runtimes) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record AppAsset(String file, String sha256, long size, String appSha256) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record RuntimeAsset(String platform, String file, String sha256, long size,
                        String runtimeSha256, String jdkVersion) {
    }

    @Override
    public ResolvedBundle resolve(RemotePlatformProbe.Platform remotePlatform) throws BundleResolveException {
        LocalBackendBundle local = cache.locateLocal();
        String releaseVersion = resolveReleaseVersion(local);
        BundlesManifest loadedManifest = null;
        boolean cachedSomething = false;

        BundleLayerSource appLayer;
        if (local != null) {
            appLayer = new BundleLayerSource(local.manifest().appSha256(), "local:app",
                    out -> SshdRemoteDeployer.writeTarGz(local.stageDir(), "app", out));
        } else {
            if (releaseVersion == null) {
                throw new BundleResolveException(RemoteDeployFailureCode.BUNDLE_UNAVAILABLE,
                        "本机缺少后端运行产物，且当前为开发态未配置 lingxi.bundle.release-version");
            }
            loadedManifest = fetchAndVerifyManifest(releaseVersion);
            if (loadedManifest.app() == null || isBlank(loadedManifest.app().file())) {
                throw new BundleResolveException(RemoteDeployFailureCode.BUNDLE_VERIFY_FAILED,
                        "Release 清单缺少 app 层条目");
            }
            Path appTar = ensureCachedArchive(releaseVersion, loadedManifest.app().file(), loadedManifest.app().sha256());
            cachedSomething = true;
            appLayer = BundleLayerSource.fromArchiveFile(appTar, loadedManifest.app().appSha256());
        }

        RuntimeOutcome runtimeOutcome = resolveRuntime(remotePlatform, local, releaseVersion, loadedManifest);
        cachedSomething = cachedSomething || runtimeOutcome.wroteCache();
        if (cachedSomething && releaseVersion != null) {
            cache.pruneOldVersions(releaseVersion);
        }

        if (local != null) {
            return new ResolvedBundle(local.manifest().version(), local.manifest().protocolVersion(),
                    local.manifest().jvmArgs(), appLayer, runtimeOutcome.layer());
        }
        return new ResolvedBundle(loadedManifest.version(), loadedManifest.protocolVersion(),
                DEFAULT_JVM_ARGS, appLayer, runtimeOutcome.layer());
    }

    private record RuntimeOutcome(BundleLayerSource layer, boolean wroteCache) {
    }

    private RuntimeOutcome resolveRuntime(RemotePlatformProbe.Platform remotePlatform,
                                          LocalBackendBundle local,
                                          String releaseVersion,
                                          BundlesManifest alreadyLoaded) throws BundleResolveException {
        if ("musl".equals(remotePlatform.libc())) {
            // musl 上 glibc 运行时镜像无法执行，probe 阶段已要求远端具备系统 Java 21+
            return new RuntimeOutcome(null, false);
        }
        if (local != null && SshdRemoteDeployer.isLocalRuntimeUsable(local, remotePlatform)) {
            BundleLayerSource source = new BundleLayerSource(local.manifest().runtimeSha256(), "local:runtime",
                    out -> SshdRemoteDeployer.writeTarGz(local.stageDir(), "runtime", out));
            return new RuntimeOutcome(source, false);
        }
        if (releaseVersion == null) {
            if (remotePlatform.hasUsableJava()) {
                return new RuntimeOutcome(null, false);
            }
            throw new BundleResolveException(RemoteDeployFailureCode.RUNTIME_UNAVAILABLE,
                    "未找到与远端 " + remotePlatform.platformKey() + " 匹配的运行时，且远端没有 Java 21+");
        }

        BundlesManifest manifest = alreadyLoaded;
        if (manifest == null) {
            try {
                manifest = fetchAndVerifyManifest(releaseVersion);
            } catch (BundleResolveException e) {
                // 验签失败必须 fail-closed；只有「尚未发布/网络不可达」且远端自带 Java 21+ 才允许退化
                if (e.code() == RemoteDeployFailureCode.BUNDLE_DOWNLOAD_FAILED && remotePlatform.hasUsableJava()) {
                    log.info("Release {} 运行时清单不可达（{}），退化为远端系统 Java {}",
                            releaseVersion, e.getMessage(), remotePlatform.javaMajor());
                    return new RuntimeOutcome(null, false);
                }
                throw e;
            }
        }

        Optional<RuntimeAsset> matched = manifest.runtimes() == null
                ? Optional.empty()
                : manifest.runtimes().stream()
                .filter(entry -> remotePlatform.platformKey().equals(entry.platform()))
                .findFirst();
        if (matched.isEmpty()) {
            if (remotePlatform.hasUsableJava()) {
                return new RuntimeOutcome(null, false);
            }
            throw new BundleResolveException(RemoteDeployFailureCode.RUNTIME_UNAVAILABLE,
                    "Release " + releaseVersion + " 未提供 " + remotePlatform.platformKey()
                            + " 运行时，且远端没有 Java 21+");
        }

        RuntimeAsset asset = matched.get();
        try {
            Path runtimeTar = ensureCachedArchive(releaseVersion, asset.file(), asset.sha256());
            return new RuntimeOutcome(BundleLayerSource.fromArchiveFile(runtimeTar, asset.runtimeSha256()), true);
        } catch (BundleResolveException e) {
            if (e.code() == RemoteDeployFailureCode.BUNDLE_DOWNLOAD_FAILED && remotePlatform.hasUsableJava()) {
                log.info("下载 Release {} 运行时包失败（{}），退化为远端系统 Java {}",
                        releaseVersion, e.getMessage(), remotePlatform.javaMajor());
                return new RuntimeOutcome(null, false);
            }
            throw e;
        }
    }

    private BundlesManifest fetchAndVerifyManifest(String version) throws BundleResolveException {
        Path versionDir = cache.versionDir(version);
        Path manifestFile = versionDir.resolve(MANIFEST_FILE);
        Path sigFile = versionDir.resolve(SIGNATURE_FILE);

        byte[] manifestBytes;
        String signatureText;
        if (Files.isRegularFile(manifestFile) && Files.isRegularFile(sigFile)) {
            try {
                manifestBytes = Files.readAllBytes(manifestFile);
                signatureText = Files.readString(sigFile, StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new BundleResolveException(RemoteDeployFailureCode.BUNDLE_DOWNLOAD_FAILED,
                        "读取本地缓存清单失败: " + SshClientSetup.messageOf(e), e);
            }
        } else {
            URI manifestUri = assetUri(version, MANIFEST_FILE);
            URI sigUri = assetUri(version, SIGNATURE_FILE);
            try {
                manifestBytes = httpClient.fetchBytes(manifestUri, MANIFEST_TIMEOUT);
                byte[] sigBytes = httpClient.fetchBytes(sigUri, MANIFEST_TIMEOUT);
                signatureText = new String(sigBytes, StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new BundleResolveException(RemoteDeployFailureCode.BUNDLE_DOWNLOAD_FAILED,
                        "拉取 Release " + version + " 清单失败: " + SshClientSetup.messageOf(e), e);
            }
            if (!verifier.verifySignature(manifestBytes, signatureText)) {
                throw new BundleResolveException(RemoteDeployFailureCode.BUNDLE_VERIFY_FAILED,
                        "Release " + version + " 的 bundles-manifest.json 签名校验失败，已拒绝使用");
            }
            BundlesManifest parsed = parseAndValidateManifest(manifestBytes, version);
            try {
                cache.atomicWrite(manifestFile, manifestBytes);
                cache.atomicWrite(sigFile, signatureText.getBytes(StandardCharsets.UTF_8));
            } catch (IOException e) {
                log.warn("缓存 Release 清单失败（继续使用已验签内存数据）: {}", SshClientSetup.messageOf(e));
            }
            return parsed;
        }

        if (!verifier.verifySignature(manifestBytes, signatureText)) {
            throw new BundleResolveException(RemoteDeployFailureCode.BUNDLE_VERIFY_FAILED,
                    "本地缓存的 Release " + version + " 清单签名校验失败，请清理 backend-bundles 缓存后重试");
        }
        return parseAndValidateManifest(manifestBytes, version);
    }

    private BundlesManifest parseAndValidateManifest(byte[] manifestBytes, String expectedVersion)
            throws BundleResolveException {
        BundlesManifest manifest;
        try {
            manifest = JSON.readValue(manifestBytes, BundlesManifest.class);
        } catch (IOException e) {
            throw new BundleResolveException(RemoteDeployFailureCode.BUNDLE_VERIFY_FAILED,
                    "bundles-manifest.json 格式损坏: " + SshClientSetup.messageOf(e), e);
        }
        if (manifest.schemaVersion() != SUPPORTED_SCHEMA_VERSION) {
            throw new BundleResolveException(RemoteDeployFailureCode.BUNDLE_VERIFY_FAILED,
                    "不支持的 bundles-manifest schemaVersion: " + manifest.schemaVersion());
        }
        if (!expectedVersion.equals(manifest.version())) {
            throw new BundleResolveException(RemoteDeployFailureCode.BUNDLE_VERIFY_FAILED,
                    "bundles-manifest 版本不匹配：期望 " + expectedVersion + "，实际 " + manifest.version());
        }
        if (manifest.protocolVersion() != AppBuildInfo.PROTOCOL_VERSION) {
            throw new BundleResolveException(RemoteDeployFailureCode.BUNDLE_VERIFY_FAILED,
                    "bundles-manifest 协议版本不兼容：期望 " + AppBuildInfo.PROTOCOL_VERSION
                            + "，实际 " + manifest.protocolVersion());
        }
        return manifest;
    }

    private Path ensureCachedArchive(String version, String fileName, String expectedSha256)
            throws BundleResolveException {
        if (isBlank(fileName) || fileName.contains("/") || fileName.contains("\\") || fileName.contains("..")) {
            throw new BundleResolveException(RemoteDeployFailureCode.BUNDLE_VERIFY_FAILED,
                    "Release 清单包含非法文件名: " + fileName);
        }
        if (isBlank(expectedSha256)) {
            throw new BundleResolveException(RemoteDeployFailureCode.BUNDLE_VERIFY_FAILED,
                    "Release 清单缺少 sha256: " + fileName);
        }
        Path target = cache.versionDir(version).resolve(fileName);
        try {
            if (Files.isRegularFile(target) && verifier.verifySha256(target, expectedSha256)) {
                return target;
            }
            Files.deleteIfExists(target);
        } catch (IOException e) {
            throw new BundleResolveException(RemoteDeployFailureCode.BUNDLE_DOWNLOAD_FAILED,
                    "检查缓存文件失败: " + fileName, e);
        }

        Path tempFile = target.resolveSibling(fileName + ".part");
        try {
            Files.createDirectories(target.getParent());
            httpClient.downloadToFile(assetUri(version, fileName), tempFile, ARCHIVE_TIMEOUT);
            if (!verifier.verifySha256(tempFile, expectedSha256)) {
                Files.deleteIfExists(tempFile);
                throw new BundleResolveException(RemoteDeployFailureCode.BUNDLE_VERIFY_FAILED,
                        "下载文件 SHA-256 校验失败: " + fileName);
            }
            cache.promoteTempFile(tempFile, target);
            return target;
        } catch (BundleResolveException e) {
            throw e;
        } catch (IOException e) {
            deleteQuietly(tempFile);
            throw new BundleResolveException(RemoteDeployFailureCode.BUNDLE_DOWNLOAD_FAILED,
                    "下载 Release 资产失败（" + fileName + "）: " + SshClientSetup.messageOf(e), e);
        }
    }

    private String resolveReleaseVersion(LocalBackendBundle local) {
        String override = cache.properties().releaseVersion();
        if (!isBlank(override)) {
            return override;
        }
        if (local != null && !isBlank(local.manifest().version())) {
            return local.manifest().version();
        }
        String appVersion = AppBuildInfo.version();
        return "dev".equals(appVersion) ? null : appVersion;
    }

    private URI assetUri(String version, String fileName) {
        String base = cache.properties().releaseBaseUrl();
        return URI.create(base + "/v" + version + "/" + fileName);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static void deleteQuietly(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException ignored) {
            // 临时残留不覆盖主错误
        }
    }
}
