package com.summit.lx.ssh.application;

import com.summit.lx.profile.infrastructure.archive.ProfileArchive;
import lombok.RequiredArgsConstructor;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * SSH 部署用的本机配置打包器：直接复用 {@link ProfileArchive} 的受管文件清单与机器字段剥离规则，
 * 避免与离线配置包各维护一套口径。
 *
 * <p>SSH 通道本身已加密且校验 {@code known_hosts}，因此这里直接在内存中生成剥离后的
 * {@code tar.gz} 流送入远端，不在本机落盘明文临时文件、也不要求口令。</p>
 */
@Component
@RequiredArgsConstructor
public class RemoteConfigBundle {

    private final ProfileArchive archive;

    /**
     * 准备好的待同步配置载荷。
     *
     * @param files         待写入远端 {@code config/} 的「文件名 → JSON 正文」
     * @param counts        各文件记录条数（同时完成 JSON 合法性校验）
     * @param clearedFields 已剥离的本机专属字段标识
     */
    public record Prepared(Map<String, String> files, Map<String, Integer> counts, List<String> clearedFields) {
    }

    /** 读取本机受管配置、剥离机器相关字段，并在提供远端现有配置时回填远端本机路径。 */
    public Prepared prepare(Map<String, String> existingRemoteFiles) {
        ProfileArchive.StrippedPayload stripped = archive.strip(archive.readManaged());
        Map<String, Integer> counts = archive.countsOf(stripped.files());
        Map<String, String> finalFiles = (existingRemoteFiles == null || existingRemoteFiles.isEmpty())
                ? stripped.files()
                : archive.retainMachineLocalFields(stripped.files(), existingRemoteFiles);
        return new Prepared(finalFiles, counts, stripped.clearedFields());
    }

    /**
     * 把受管配置写成 POSIX {@code tar.gz} 流：所有文件强制 {@code 0600}，避免模型密钥被同机其他用户读取。
     */
    public static void writeConfigTarGz(Map<String, String> files, OutputStream out) throws IOException {
        try (GzipCompressorOutputStream gzip = new GzipCompressorOutputStream(out);
             TarArchiveOutputStream tar = new TarArchiveOutputStream(gzip)) {
            tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX);
            tar.setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX);
            for (Map.Entry<String, String> entry : files.entrySet()) {
                byte[] bytes = entry.getValue().getBytes(StandardCharsets.UTF_8);
                TarArchiveEntry archiveEntry = new TarArchiveEntry(entry.getKey());
                archiveEntry.setSize(bytes.length);
                archiveEntry.setMode(0600);
                tar.putArchiveEntry(archiveEntry);
                tar.write(bytes);
                tar.closeArchiveEntry();
            }
            tar.finish();
        }
    }
}
