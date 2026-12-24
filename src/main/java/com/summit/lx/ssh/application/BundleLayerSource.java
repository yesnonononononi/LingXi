package com.summit.lx.ssh.application;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 可流式推送到远端的一层后端产物（{@code app} 或 {@code runtime}）。
 *
 * <p>来源可以是本机随包目录（现场打 {@code tar.gz}），也可以是已验签的本地缓存归档
 * （直接透传原字节，保留 Linux runner 生成的可执行位与符号链接，绝不在 Windows 上解包重打）。</p>
 *
 * @param sha256      逻辑层指纹（{@code appSha256} 或 {@code runtimeSha256}），写入远端清单用于幂等比对
 * @param description 排障用的来源描述
 * @param writer      将 {@code tar.gz} 写入远端 SSH stdin 的流式出口
 */
public record BundleLayerSource(String sha256, String description, TarWriter writer) {

    @FunctionalInterface
    public interface TarWriter {
        void writeTo(OutputStream out) throws IOException;
    }

    /** 直接透传已验签的缓存 {@code .tar.gz} 文件，避免跨平台解包丢失权限位。 */
    public static BundleLayerSource fromArchiveFile(Path tarGzFile, String sha256) {
        return new BundleLayerSource(sha256, "cache:" + tarGzFile.getFileName(), out -> Files.copy(tarGzFile, out));
    }
}
