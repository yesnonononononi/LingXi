package com.summit.lx.ssh.infrastructure;

import com.summit.lx.shared.artifact.ArtifactDownloader;
import com.summit.lx.shared.storage.DataDirectoryRoot;
import com.summit.lx.shared.storage.StorageLayout;
import com.summit.lx.ssh.application.LocalBackendBundle;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * 后端分发包本地缓存与随包目录定位器（落盘在 {@code <lingxi.data.dir>/backend-bundles/v<version>/}）。
 */
@Slf4j
@Component
public class BundleCacheStore {

    private final Path cacheRoot;
    private final Path applicationDirectory;
    private final BundleReleaseProperties properties;

    @Autowired
    public BundleCacheStore(@Value("${lingxi.data.dir}") String dataDir,
                            @Value("${lingxi.sandbox.application-directory:#{null}}") String applicationDirectory,
                            BundleReleaseProperties properties) {
        this(StorageLayout.of(dataDir).root(DataDirectoryRoot.BACKEND_BUNDLES),
                applicationDirectory == null ? null : Path.of(applicationDirectory).toAbsolutePath().normalize(),
                properties);
    }

    BundleCacheStore(Path cacheRoot, Path applicationDirectory, BundleReleaseProperties properties) {
        this.cacheRoot = cacheRoot;
        this.applicationDirectory = applicationDirectory;
        this.properties = properties;
    }

    public BundleReleaseProperties properties() {
        return properties;
    }

    /** 定位本机随包或开发态刚构建好的后端产物目录；没有则返回 {@code null}。 */
    public LocalBackendBundle locateLocal() {
        return LocalBackendBundle.locate(applicationDirectory);
    }

    /** 某个版本的缓存目录。 */
    public Path versionDir(String version) {
        return cacheRoot.resolve("v" + version);
    }

    /** 原子写入小文件（清单、签名）。 */
    public void atomicWrite(Path target, byte[] bytes) throws IOException {
        Files.createDirectories(target.getParent());
        Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
        Files.write(tmp, bytes);
        promoteTempFile(tmp, target);
    }

    /** 把已校验完的临时文件原子替换到最终缓存文件名。 */
    public void promoteTempFile(Path tempFile, Path target) throws IOException {
        Files.createDirectories(target.getParent());
        try {
            Files.move(tempFile, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException fallback) {
            Files.move(tempFile, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** 只保留最近 {@link BundleReleaseProperties#keepCachedVersions()} 个版本目录（当前版本永不删除）。 */
    public void pruneOldVersions(String keepVersion) {
        if (!Files.isDirectory(cacheRoot)) {
            return;
        }
        String keepName = "v" + keepVersion;
        int keepLimit = properties.keepCachedVersions();
        try (Stream<Path> children = Files.list(cacheRoot)) {
            List<Path> versionDirs = children
                    .filter(Files::isDirectory)
                    .filter(path -> path.getFileName().toString().startsWith("v"))
                    .sorted(Comparator.comparing(BundleCacheStore::lastModified).reversed()
                            .thenComparing(path -> path.getFileName().toString(), Comparator.reverseOrder()))
                    .toList();
            int retained = 0;
            for (Path dir : versionDirs) {
                boolean isCurrent = keepName.equals(dir.getFileName().toString());
                if (isCurrent || retained < keepLimit) {
                    retained++;
                    continue;
                }
                ArtifactDownloader.deleteRecursively(dir);
            }
        } catch (IOException e) {
            log.warn("清理旧后端产物缓存失败: {}", e.getMessage());
        }
    }

    private static FileTime lastModified(Path path) {
        try {
            return Files.getLastModifiedTime(path);
        } catch (IOException e) {
            return FileTime.fromMillis(0);
        }
    }
}
