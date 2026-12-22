package com.summit.dp.shared.artifact;

import com.summit.dp.shared.exception.ClientException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

/**
 * 远程制品下载与原子落盘器（本地语音运行时/模型、随包 CLI 的前置 Node 运行时共用这一份）。
 *
 * <p>流水线：下载至 {@code <targetId>.part}（支持 HTTP Range 断点续传与国内镜像回落）
 * → 校验 SHA-256 → 解压至 {@code <targetId>.tmp} → 按清单 prune 剔除无用大户、校验必备文件齐全
 * → {@code ATOMIC_MOVE} 至 {@code <targetId>/} 并删除 {@code .part}。</p>
 */
@Component
@Slf4j
public class ArtifactDownloader {

    private static final int BUFFER_SIZE = 64 * 1024;
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(20);
    private static final Duration REQUEST_TIMEOUT = Duration.ofMinutes(30);

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(CONNECT_TIMEOUT)
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    /** 下载参数集合。 */
    public record DownloadSpec(
            String targetId,
            ArtifactSpec artifact,
            Long expectedSizeBytes,
            Path rootDir
    ) {
    }

    /** 实时下载进度回调。 */
    @FunctionalInterface
    public interface ProgressListener {
        void onProgress(long downloadedBytes, long totalBytes);
    }

    /** 执行完整的下载、校验、解压与原子落盘流程。 */
    public void downloadAndInstall(DownloadSpec spec, BooleanSupplier cancelled, ProgressListener progress)
            throws IOException, InterruptedException {
        ArtifactSpec artifact = spec.artifact();
        String unavailable = artifact == null ? "清单缺少制品信息" : artifact.unavailableReason();
        if (unavailable != null) {
            throw new ClientException(unavailable);
        }
        Files.createDirectories(spec.rootDir());
        Path partFile = spec.rootDir().resolve(spec.targetId() + ".part");
        Path tmpDir = spec.rootDir().resolve(spec.targetId() + ".tmp");
        Path finalDir = spec.rootDir().resolve(spec.targetId());

        downloadWithFallback(spec, partFile, cancelled, progress);
        throwIfCancelled(cancelled);

        verifySha256(partFile, artifact.sha256(), cancelled);
        throwIfCancelled(cancelled);

        deleteRecursively(tmpDir);
        Files.createDirectories(tmpDir);
        ArtifactExtractor.extract(partFile, artifact.primaryUrl(), tmpDir, cancelled, artifact.keepOnly());
        throwIfCancelled(cancelled);

        verifyRequiredFiles(tmpDir, artifact);
        pruneUnused(tmpDir, artifact);
        moveAtomically(tmpDir, finalDir);
        Files.deleteIfExists(partFile);
    }

    private void downloadWithFallback(DownloadSpec spec, Path partFile,
                                      BooleanSupplier cancelled, ProgressListener progress)
            throws IOException, InterruptedException {
        ArtifactSpec artifact = spec.artifact();
        try {
            downloadFromUrl(artifact.primaryUrl(), partFile, spec.expectedSizeBytes(), cancelled, progress);
        } catch (CancellationException | InterruptedException cancelledError) {
            throw cancelledError;
        } catch (IOException primaryFailure) {
            String mirror = artifact.mirrorUrl();
            if (mirror == null || mirror.isBlank()) {
                throw primaryFailure;
            }
            log.warn("主下载地址失败，切换镜像重试: target={}, reason={}",
                    spec.targetId(), primaryFailure.getMessage());
            throwIfCancelled(cancelled);
            downloadFromUrl(mirror, partFile, spec.expectedSizeBytes(), cancelled, progress);
        }
    }

    private void downloadFromUrl(String url, Path partFile, Long expectedSizeBytes,
                                 BooleanSupplier cancelled, ProgressListener progress)
            throws IOException, InterruptedException {
        long existing = Files.isRegularFile(partFile) ? Files.size(partFile) : 0L;
        if (expectedSizeBytes != null && expectedSizeBytes > 0 && existing == expectedSizeBytes) {
            progress.onProgress(existing, expectedSizeBytes);
            return;
        }
        int status = sendAndWrite(url, partFile, existing, expectedSizeBytes, cancelled, progress);
        if (status == 416) {
            // 断点长度超出远端文件大小时清空残留并从头下载一次。
            Files.deleteIfExists(partFile);
            int retryStatus = sendAndWrite(url, partFile, 0L, expectedSizeBytes, cancelled, progress);
            if (retryStatus != 200) {
                throw new IOException("下载失败，HTTP " + retryStatus + ": " + url);
            }
        }
    }

    private int sendAndWrite(String url, Path partFile, long offset, Long expectedSizeBytes,
                             BooleanSupplier cancelled, ProgressListener progress)
            throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url))
                .timeout(REQUEST_TIMEOUT)
                .header("User-Agent", "LingXi-Artifact-Downloader")
                .GET();
        if (offset > 0) {
            request.header("Range", "bytes=" + offset + "-");
        }
        HttpResponse<InputStream> response = http.send(request.build(), HttpResponse.BodyHandlers.ofInputStream());
        int status = response.statusCode();
        try (InputStream input = response.body()) {
            if (status == 416) {
                return status;
            }
            if (status != 200 && status != 206) {
                throw new IOException("下载失败，HTTP " + status + ": " + url);
            }
            boolean append = status == 206 && offset > 0;
            long written = append ? offset : 0L;
            long total = resolveTotalBytes(response, status, written, expectedSizeBytes);
            progress.onProgress(written, total);

            StandardOpenOption[] options = append
                    ? new StandardOpenOption[]{StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.APPEND}
                    : new StandardOpenOption[]{StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING};
            byte[] buffer = new byte[BUFFER_SIZE];
            try (OutputStream output = Files.newOutputStream(partFile, options)) {
                int read;
                while ((read = input.read(buffer)) != -1) {
                    throwIfCancelled(cancelled);
                    output.write(buffer, 0, read);
                    written += read;
                    progress.onProgress(written, total);
                }
            }
            return status;
        }
    }

    private static long resolveTotalBytes(HttpResponse<?> response, int status, long baseOffset, Long expectedSizeBytes) {
        if (status == 206) {
            String contentRange = response.headers().firstValue("Content-Range").orElse("");
            int slash = contentRange.lastIndexOf('/');
            if (slash >= 0 && slash + 1 < contentRange.length()) {
                String totalText = contentRange.substring(slash + 1).trim();
                if (!"*".equals(totalText)) {
                    try {
                        return Long.parseLong(totalText);
                    } catch (NumberFormatException ignored) {
                        // 回落 Content-Length 或清单大小
                    }
                }
            }
        }
        long contentLength = response.headers().firstValueAsLong("Content-Length").orElse(-1L);
        if (contentLength > 0) {
            return status == 206 ? baseOffset + contentLength : contentLength;
        }
        return expectedSizeBytes == null ? -1L : expectedSizeBytes;
    }

    private static void verifySha256(Path file, String expectedSha256, BooleanSupplier cancelled) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("JVM 缺少 SHA-256 摘要算法", impossible);
        }
        byte[] buffer = new byte[BUFFER_SIZE];
        try (InputStream input = new DigestInputStream(Files.newInputStream(file), digest)) {
            while (input.read(buffer) != -1) {
                throwIfCancelled(cancelled);
            }
        }
        String actual = HexFormat.of().formatHex(digest.digest());
        if (!actual.equalsIgnoreCase(expectedSha256.trim())) {
            Files.deleteIfExists(file);
            throw new IOException("下载文件校验失败（SHA-256 不匹配）: 期望 " + expectedSha256 + "，实际 " + actual);
        }
    }

    private static void verifyRequiredFiles(Path tmpDir, ArtifactSpec artifact) throws IOException {
        for (String relative : artifact.requiredFiles()) {
            Path target = tmpDir.resolve(relative).normalize();
            if (!target.startsWith(tmpDir.toAbsolutePath().normalize()) || !Files.isRegularFile(target)) {
                throw new IOException("解压后缺少必备文件: " + relative);
            }
        }
    }

    /** 删除清单里声明用不到的大体积文件/目录；不存在则直接跳过。 */
    static void pruneUnused(Path tmpDir, ArtifactSpec artifact) throws IOException {
        Path root = tmpDir.toAbsolutePath().normalize();
        for (String relative : artifact.prune()) {
            Path target = tmpDir.resolve(relative).normalize();
            if (!target.startsWith(root)) {
                throw new IOException("要删除的文件越出解压目录: " + relative);
            }
            if (Files.isDirectory(target)) {
                deleteRecursively(target);
            } else {
                Files.deleteIfExists(target);
            }
        }
    }

    private static void moveAtomically(Path tmpDir, Path finalDir) throws IOException {
        if (Files.exists(finalDir)) {
            deleteRecursively(finalDir);
        }
        try {
            Files.move(tmpDir, finalDir, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException fallback) {
            Files.move(tmpDir, finalDir, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void throwIfCancelled(BooleanSupplier cancelled) {
        if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted()) {
            throw new CancellationException("已取消下载");
        }
    }

    /** 递归删除目录或文件；目标不存在时直接返回。 */
    public static void deleteRecursively(Path target) throws IOException {
        if (target == null || !Files.exists(target)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(target)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }
}
