package com.summit.lx.shared.artifact;

import com.summit.lx.shared.platform.PlatformId;
import org.apache.commons.compress.archivers.ArchiveEntry;
import org.apache.commons.compress.archivers.ArchiveInputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveInputStream;
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;

/**
 * 压缩包安全解压器：支持 {@code .tar.bz2}、{@code .tar.gz} 与 {@code .zip}。
 *
 * <p>自动剥离所有条目共享的单一顶层目录（等价 {@code --strip-components=1}），
 * 校验目标路径不越出解压根目录，跳过符号链接/硬链接以防目录穿越，并在非 Windows
 * 平台为 {@code bin/} 下文件补齐可执行位。</p>
 *
 * <p>{@code keepOnly} 非空时只解出白名单里的文件（条目路径精确相等或以该条目为目录前缀），
 * 其余条目直接跳过 —— 用于「几十 MB 的归档里只要一个 exe」这类制品。</p>
 */
public final class ArtifactExtractor {

    private static final int BUFFER_SIZE = 64 * 1024;

    private ArtifactExtractor() {
    }

    /**
     * 将归档文件解压到目标目录。
     *
     * @param archiveFile 压缩包路径
     * @param archiveName 用于判断压缩格式的原始文件名或 URL
     * @param targetDir   已创建的目标目录
     * @param cancelled   取消信号；触发后抛 {@link CancellationException}
     * @param keepOnly    只解出的文件白名单；空表示全量解压
     */
    public static void extract(Path archiveFile, String archiveName, Path targetDir, BooleanSupplier cancelled,
                               List<String> keepOnly) throws IOException {
        Path normalizedRoot = targetDir.toAbsolutePath().normalize();
        String lowerName = archiveName == null ? "" : archiveName.toLowerCase(Locale.ROOT);
        List<String> whiteList = keepOnly == null ? List.of() : keepOnly;
        boolean filtered = !whiteList.isEmpty();
        String singleTopPrefix = detectSingleTopPrefix(archiveFile, lowerName, cancelled);

        byte[] buffer = new byte[BUFFER_SIZE];
        try (ArchiveInputStream<?> stream = openArchive(archiveFile, lowerName)) {
            ArchiveEntry entry;
            while ((entry = stream.getNextEntry()) != null) {
                throwIfCancelled(cancelled);
                if (isLinkEntry(entry)) {
                    continue;
                }
                String relative = stripPrefix(normalizeEntryName(entry.getName()), singleTopPrefix);
                if (relative.isEmpty()) {
                    continue;
                }
                if (entry.isDirectory()) {
                    // 过滤模式下的目录按需由文件路径创建，不必先建一堆空目录。
                    if (!filtered) {
                        Files.createDirectories(resolveSafe(normalizedRoot, relative));
                    }
                    continue;
                }
                if (filtered && !matchesWhiteList(relative, whiteList)) {
                    continue;
                }
                Path destination = resolveSafe(normalizedRoot, relative);
                Files.createDirectories(destination.getParent());
                try (OutputStream output = Files.newOutputStream(destination)) {
                    int read;
                    while ((read = stream.read(buffer)) != -1) {
                        throwIfCancelled(cancelled);
                        output.write(buffer, 0, read);
                    }
                }
                if (!PlatformId.isWindows() && isExecutableEntry(relative)) {
                    destination.toFile().setExecutable(true, false);
                }
            }
        }
    }

    private static boolean matchesWhiteList(String relative, List<String> whiteList) {
        for (String keeper : whiteList) {
            if (keeper == null || keeper.isBlank()) {
                continue;
            }
            String normalized = keeper.endsWith("/") ? keeper : keeper + "/";
            if (relative.equals(keeper) || relative.startsWith(normalized)) {
                return true;
            }
        }
        return false;
    }

    private static String detectSingleTopPrefix(Path archiveFile, String lowerName, BooleanSupplier cancelled)
            throws IOException {
        String candidate = null;
        try (ArchiveInputStream<?> stream = openArchive(archiveFile, lowerName)) {
            ArchiveEntry entry;
            while ((entry = stream.getNextEntry()) != null) {
                throwIfCancelled(cancelled);
                String normalized = normalizeEntryName(entry.getName());
                if (normalized.isEmpty()) {
                    continue;
                }
                int slash = normalized.indexOf('/');
                if (slash < 0) {
                    return null;
                }
                String top = normalized.substring(0, slash);
                if (candidate == null) {
                    candidate = top;
                } else if (!candidate.equals(top)) {
                    return null;
                }
            }
        }
        return candidate;
    }

    private static ArchiveInputStream<?> openArchive(Path archiveFile, String lowerName) throws IOException {
        InputStream buffered = new BufferedInputStream(Files.newInputStream(archiveFile), BUFFER_SIZE);
        try {
            if (lowerName.endsWith(".tar.bz2") || lowerName.endsWith(".tbz2")) {
                return new TarArchiveInputStream(new BZip2CompressorInputStream(buffered));
            }
            if (lowerName.endsWith(".tar.gz") || lowerName.endsWith(".tgz")) {
                return new TarArchiveInputStream(new GzipCompressorInputStream(buffered));
            }
            if (lowerName.endsWith(".zip")) {
                return new ZipArchiveInputStream(buffered);
            }
            throw new IOException("不支持的归档格式: " + lowerName);
        } catch (IOException | RuntimeException failure) {
            buffered.close();
            throw failure;
        }
    }

    private static boolean isLinkEntry(ArchiveEntry entry) {
        if (entry instanceof TarArchiveEntry tar) {
            return tar.isSymbolicLink() || tar.isLink();
        }
        if (entry instanceof ZipArchiveEntry zip) {
            return zip.isUnixSymlink();
        }
        return false;
    }

    private static String normalizeEntryName(String raw) {
        if (raw == null) {
            return "";
        }
        String normalized = raw.replace('\\', '/').trim();
        while (normalized.startsWith("./")) {
            normalized = normalized.substring(2);
        }
        while (normalized.startsWith("/")) {
            normalized = normalized.substring(1);
        }
        return normalized;
    }

    private static String stripPrefix(String name, String singleTopPrefix) {
        if (name.isEmpty()) {
            return "";
        }
        if (singleTopPrefix == null) {
            return name;
        }
        if (name.equals(singleTopPrefix) || name.equals(singleTopPrefix + "/")) {
            return "";
        }
        String prefix = singleTopPrefix + "/";
        return name.startsWith(prefix) ? name.substring(prefix.length()) : name;
    }

    private static Path resolveSafe(Path root, String relative) throws IOException {
        Path resolved = root.resolve(relative).normalize();
        if (!resolved.startsWith(root)) {
            throw new IOException("压缩包包含越界路径: " + relative);
        }
        return resolved;
    }

    private static boolean isExecutableEntry(String relative) {
        return relative.startsWith("bin/") && relative.length() > 4;
    }

    private static void throwIfCancelled(BooleanSupplier cancelled) {
        if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted()) {
            throw new CancellationException("已取消解压");
        }
    }
}
