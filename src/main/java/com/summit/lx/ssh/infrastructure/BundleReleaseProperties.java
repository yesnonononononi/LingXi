package com.summit.lx.ssh.infrastructure;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 远端后端 Release 分发包解析配置。
 *
 * @param releaseBaseUrl     GitHub Release 下载前缀（不含 {@code /v<ver>/<file>}）
 * @param releaseVersion     显式覆盖目标 Release 版本；开发态（{@code AppBuildInfo.version()=="dev"}）可据此联调
 * @param keepCachedVersions 本地缓存最多保留的版本目录数，默认 2
 * @param allowUnsafeBaseUrl 是否放宽 HTTPS 与域名白名单校验（仅限本地单元测试 mock HTTP 使用）
 */
@ConfigurationProperties("lingxi.bundle")
public record BundleReleaseProperties(
        String releaseBaseUrl,
        String releaseVersion,
        Integer keepCachedVersions,
        Boolean allowUnsafeBaseUrl
) {
    public static final String DEFAULT_RELEASE_BASE_URL =
            "https://github.com/yesnonononononi/LingXi/releases/download";

    public BundleReleaseProperties {
        releaseBaseUrl = (releaseBaseUrl == null || releaseBaseUrl.isBlank())
                ? DEFAULT_RELEASE_BASE_URL
                : releaseBaseUrl.trim().replaceAll("/+$", "");
        releaseVersion = (releaseVersion == null || releaseVersion.isBlank()) ? null : releaseVersion.trim();
        keepCachedVersions = (keepCachedVersions == null || keepCachedVersions < 1) ? 2 : keepCachedVersions;
        allowUnsafeBaseUrl = Boolean.TRUE.equals(allowUnsafeBaseUrl);
    }
}
