package com.summit.lx.cli.infrastructure.runtime;

import com.summit.lx.cli.domain.model.NodeRuntimeManifest;
import com.summit.lx.cli.domain.model.NodeRuntimeManifest.InstallStatus;
import com.summit.lx.cli.infrastructure.catalog.ClasspathNodeRuntimeCatalog;
import com.summit.lx.shared.artifact.ArtifactDownloader;
import com.summit.lx.shared.artifact.ArtifactSpec;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.storage.DataDirectoryRoot;
import com.summit.lx.shared.storage.StorageLayout;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;

/**
 * lx CLI 前置 Node 运行时的下载状态机与落盘管理器。
 *
 * <p>与语音运行时同构：状态完全由「磁盘实物 + 内存下载任务」推导，不落库、不维护第二份真源；
 * 下载走共享的 {@link ArtifactDownloader}（断点续传、镜像回落、SHA-256 校验、原子落盘），
 * 落盘目录是 {@code node-runtime/node/}。</p>
 */
@Component
@Slf4j
public class NodeRuntimeManager {

    /** 运行时在 {@code node-runtime/} 下的目录名，同时也是下载目标的 targetId。 */
    public static final String RUNTIME_DIR_NAME = "node";

    private final ClasspathNodeRuntimeCatalog catalog;
    private final ArtifactDownloader downloader;
    private final Path rootDir;

    private final AtomicReference<DownloadTask> task = new AtomicReference<>();
    private final ReentrantLock fileLock = new ReentrantLock();
    private final ExecutorService executor = Executors.newCachedThreadPool(
            Thread.ofPlatform().daemon().name("lx-node-runtime-dl-", 0).factory());

    public NodeRuntimeManager(
            ClasspathNodeRuntimeCatalog catalog,
            ArtifactDownloader downloader,
            @Value("${lingxi.data.dir}") String dataDir) {
        this.catalog = catalog;
        this.downloader = downloader;
        this.rootDir = StorageLayout.of(dataDir).root(DataDirectoryRoot.NODE_RUNTIME);
    }

    /** 进度快照（供服务层组装 VO）。 */
    public record TargetState(
            InstallStatus status,
            int percent,
            long downloadedBytes,
            long totalBytes,
            long diskBytes,
            String error
    ) {
    }

    private static final class DownloadTask {
        final AtomicBoolean cancelRequested = new AtomicBoolean(false);
        volatile int percent;
        volatile long downloadedBytes;
        volatile long totalBytes;
        volatile boolean failed;
        volatile String error;
        volatile Future<?> future;

        DownloadTask(long totalBytes) {
            this.totalBytes = totalBytes;
        }
    }

    /** 启动就绪后异步清理无主 {@code .part} / {@code .tmp} 临时产物。 */
    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        Thread.ofVirtual().name("node-runtime-cleanup").start(this::cleanupOrphans);
    }

    /** 清理无主 {@code .part} / {@code .tmp} 临时产物。 */
    public void cleanupOrphans() {
        if (!Files.isDirectory(rootDir)) {
            return;
        }
        deleteQuietly(rootDir.resolve(RUNTIME_DIR_NAME + ".part"));
        deleteQuietly(rootDir.resolve(RUNTIME_DIR_NAME + ".tmp"));
    }

    /** 停机时取消在途下载并释放线程池。 */
    @PreDestroy
    public void shutdown() {
        DownloadTask current = task.get();
        if (current != null) {
            current.cancelRequested.set(true);
            Future<?> future = current.future;
            if (future != null) {
                future.cancel(true);
            }
        }
        task.set(null);
        executor.shutdownNow();
    }

    /** 运行时落盘目录 {@code node-runtime/node/}。 */
    public Path runtimeDir() {
        return rootDir.resolve(RUNTIME_DIR_NAME);
    }

    /** 仅凭磁盘实物判断运行时必备文件是否齐全。 */
    public boolean isInstalled() {
        return catalog.runtimeForCurrentPlatform()
                .map(spec -> hasRequiredFiles(runtimeDir(), spec.artifacts()))
                .orElse(false);
    }

    /** 已安装运行时的可执行文件路径（清单 requiredFiles 的第一项）；未安装返回空。 */
    public Optional<Path> installedExecutable() {
        return catalog.runtimeForCurrentPlatform()
                .filter(spec -> hasRequiredFiles(runtimeDir(), spec.artifacts()))
                .map(spec -> runtimeDir().resolve(spec.artifacts().requiredFiles().get(0)).normalize());
    }

    /** 读取运行时状态快照。 */
    public TargetState state() {
        if (isInstalled()) {
            long diskBytes = directorySize(runtimeDir());
            return new TargetState(InstallStatus.INSTALLED, 100, diskBytes, diskBytes, diskBytes, null);
        }
        DownloadTask current = task.get();
        if (current != null) {
            if (current.failed) {
                return new TargetState(InstallStatus.FAILED, current.percent, current.downloadedBytes,
                        current.totalBytes, 0L, current.error);
            }
            return new TargetState(InstallStatus.DOWNLOADING, current.percent, current.downloadedBytes,
                    current.totalBytes, 0L, null);
        }
        long expected = catalog.runtimeForCurrentPlatform()
                .map(NodeRuntimeManifest.PlatformSpec::sizeBytes)
                .orElse(0L);
        return new TargetState(InstallStatus.NOT_INSTALLED, 0, 0L, expected, 0L, null);
    }

    /** 启动运行时下载；已安装或下载中为幂等无操作。 */
    public void startDownload() {
        if (isInstalled()) {
            return;
        }
        NodeRuntimeManifest.PlatformSpec spec = catalog.runtimeForCurrentPlatform()
                .orElseThrow(() -> new ClientException("当前平台暂未提供 Node 运行时: " + catalog.currentPlatformId()));
        String unavailable = spec.artifacts() == null
                ? "清单缺少运行时制品信息" : spec.artifacts().unavailableReason();
        if (unavailable != null) {
            throw new ClientException("Node 运行时暂不可下载: " + unavailable);
        }
        DownloadTask existing = task.get();
        if (existing != null && !existing.failed && !existing.cancelRequested.get()) {
            return;
        }
        long total = spec.sizeBytes() == null ? 0L : spec.sizeBytes();
        DownloadTask fresh = new DownloadTask(total);
        if (!task.compareAndSet(existing, fresh)) {
            return;
        }
        fresh.future = executor.submit(() -> runDownload(fresh, spec));
    }

    /** 取消进行中的下载。 */
    public void cancelDownload() {
        DownloadTask current = task.get();
        if (current == null) {
            return;
        }
        current.cancelRequested.set(true);
        task.compareAndSet(current, null);
        Future<?> future = current.future;
        if (future != null) {
            future.cancel(true);
        }
    }

    /** 卸载运行时产物；下载中拒绝卸载。 */
    public void uninstall() {
        DownloadTask current = task.get();
        if (current != null && !current.failed && !current.cancelRequested.get()) {
            throw new ClientException("Node 运行时正在下载中，请先取消下载");
        }
        fileLock.lock();
        try {
            task.set(null);
            ArtifactDownloader.deleteRecursively(runtimeDir());
            deleteQuietly(rootDir.resolve(RUNTIME_DIR_NAME + ".part"));
            deleteQuietly(rootDir.resolve(RUNTIME_DIR_NAME + ".tmp"));
        } catch (IOException failure) {
            throw new ClientException("卸载 Node 运行时失败: " + failure.getMessage(), failure);
        } finally {
            fileLock.unlock();
        }
    }

    private void runDownload(DownloadTask current, NodeRuntimeManifest.PlatformSpec spec) {
        fileLock.lock();
        try {
            if (isCancelled(current)) {
                return;
            }
            if (!isInstalled()) {
                ArtifactDownloader.DownloadSpec downloadSpec = new ArtifactDownloader.DownloadSpec(
                        RUNTIME_DIR_NAME, spec.artifacts(), spec.sizeBytes(), rootDir);
                downloader.downloadAndInstall(downloadSpec, () -> isCancelled(current), (downloaded, total) -> {
                    current.downloadedBytes = downloaded;
                    current.totalBytes = total > 0 ? total : current.totalBytes;
                    current.percent = calcPercent(downloaded, current.totalBytes);
                });
            }
            task.compareAndSet(current, null);
        } catch (CancellationException | InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            task.compareAndSet(current, null);
        } catch (Exception failure) {
            if (isCancelled(current)) {
                task.compareAndSet(current, null);
                return;
            }
            log.warn("下载 Node 运行时失败: reason={}", failure.getMessage());
            current.failed = true;
            current.error = failure.getMessage() == null || failure.getMessage().isBlank()
                    ? "Node 运行时下载失败，请检查网络后重试" : failure.getMessage();
        } finally {
            if (isCancelled(current)) {
                deleteQuietly(rootDir.resolve(RUNTIME_DIR_NAME + ".part"));
                deleteQuietly(rootDir.resolve(RUNTIME_DIR_NAME + ".tmp"));
            }
            fileLock.unlock();
        }
    }

    private static boolean isCancelled(DownloadTask current) {
        return current.cancelRequested.get() || Thread.currentThread().isInterrupted();
    }

    private static boolean hasRequiredFiles(Path directory, ArtifactSpec artifact) {
        if (artifact == null || artifact.requiredFiles().isEmpty() || !Files.isDirectory(directory)) {
            return false;
        }
        Path root = directory.toAbsolutePath().normalize();
        for (String relative : artifact.requiredFiles()) {
            Path target = root.resolve(relative).normalize();
            if (!target.startsWith(root) || !Files.isRegularFile(target)) {
                return false;
            }
        }
        return true;
    }

    private static int calcPercent(long downloaded, long total) {
        if (total <= 0) {
            return 0;
        }
        return (int) Math.min(99L, Math.max(0L, downloaded * 100L / total));
    }

    private static long directorySize(Path directory) {
        if (!Files.isDirectory(directory)) {
            return 0L;
        }
        try (var paths = Files.walk(directory)) {
            return paths.filter(Files::isRegularFile).mapToLong(path -> {
                try {
                    return Files.size(path);
                } catch (IOException ignored) {
                    return 0L;
                }
            }).sum();
        } catch (IOException ignored) {
            return 0L;
        }
    }

    private static void deleteQuietly(Path target) {
        try {
            ArtifactDownloader.deleteRecursively(target);
        } catch (IOException failure) {
            log.warn("清理 Node 运行时临时文件失败: path={}, reason={}", target, failure.getMessage());
        }
    }
}
