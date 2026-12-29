package com.summit.lx.shared.artifact;

import com.summit.lx.shared.exception.ClientException;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Stream;

/**
 * 可下载制品安装状态机的唯一编排入口：一个实例管一个根目录下的一组目标。
 *
 * <p>负责目标级生命周期 —— 磁盘实物判定是否已装、内存任务表追踪进度、取消与失败可重试、
 * 下载中拒绝卸载、启动清理无主临时产物。真正的下载、校验与原子落盘复用
 * {@link ArtifactDownloader}；清单内容由领域侧的 {@link ArtifactTargetCatalog} 提供。
 * 领域侧只依赖本类，不再各自复写状态机。</p>
 *
 * <p>目录布局：{@code <rootDir>/<targetId>/} 为最终产物，{@code <targetId>.part} /
 * {@code <targetId>.tmp} 为下载与解压中的临时产物。取消时先置取消位并摘除任务，临时文件由持有目标锁的
 * 工作线程在 {@code finally} 内删除，避免旧任务的清理误删新任务的产物。</p>
 */
@Slf4j
public class ArtifactInstallManager {

    private final ArtifactDownloader downloader;
    private final ArtifactTargetCatalog catalog;
    private final Path rootDir;
    private final String label;

    /** 进行中或最近一次失败的任务，键 = targetId。 */
    private final ConcurrentHashMap<String, InstallTask> tasks = new ConcurrentHashMap<>();
    /** 目标级文件锁：保护 .part / .tmp / 最终目录的写删串行化。 */
    private final ConcurrentHashMap<String, ReentrantLock> fileLocks = new ConcurrentHashMap<>();
    private final ExecutorService executor;

    private ArtifactInstallManager(Builder builder) {
        this.downloader = builder.downloader;
        this.catalog = builder.catalog;
        this.rootDir = builder.rootDir;
        this.label = builder.label;
        this.executor = Executors.newCachedThreadPool(
                Thread.ofPlatform().daemon().name("lx-" + builder.label + "-dl-", 0).factory());
    }

    /** 构造 {@link ArtifactInstallManager}：下载器、目标来源、根目录与日志/线程标签。 */
    public static final class Builder {
        private ArtifactDownloader downloader;
        private ArtifactTargetCatalog catalog;
        private Path rootDir;
        private String label;

        public Builder downloader(ArtifactDownloader value) {
            this.downloader = value;
            return this;
        }

        public Builder catalog(ArtifactTargetCatalog value) {
            this.catalog = value;
            return this;
        }

        public Builder rootDir(Path value) {
            this.rootDir = value;
            return this;
        }

        /** 日志与线程名标签（英文短名，如 {@code node-runtime}）。 */
        public Builder label(String value) {
            this.label = value;
            return this;
        }

        public ArtifactInstallManager build() {
            return new ArtifactInstallManager(this);
        }
    }

    public static Builder builder() {
        return new Builder();
    }

    /** 制品落盘根目录。 */
    public Path rootDir() {
        return rootDir;
    }

    /** 目标落盘目录 {@code <rootDir>/<targetId>}。 */
    public Path targetDir(String targetId) {
        return rootDir.resolve(targetId);
    }

    /** 仅凭磁盘实物判断目标必备文件是否齐全。 */
    public boolean isInstalled(ArtifactTarget target) {
        return hasRequiredFiles(targetDir(target.targetId()), target.artifact());
    }

    /** 读取目标当前状态快照。 */
    public InstallState state(ArtifactTarget target) {
        Path dir = targetDir(target.targetId());
        if (isInstalled(target)) {
            long diskBytes = directorySize(dir);
            return new InstallState(InstallStatus.INSTALLED, 100, diskBytes, diskBytes, diskBytes, null);
        }
        InstallTask task = tasks.get(target.targetId());
        if (task != null) {
            if (task.failed) {
                return new InstallState(InstallStatus.FAILED, task.percent, task.downloadedBytes,
                        task.totalBytes, 0L, task.error);
            }
            return new InstallState(InstallStatus.DOWNLOADING, task.percent, task.downloadedBytes,
                    task.totalBytes, 0L, null);
        }
        long expected = target.sizeBytes() == null ? 0L : target.sizeBytes();
        return new InstallState(InstallStatus.NOT_INSTALLED, 0, 0L, expected, 0L, null);
    }

    /**
     * 启动目标下载：已安装或下载中为幂等无操作，失败之后可重试。
     *
     * @param onInstalled 安装完成后的领域回调，可为 {@code null}；回调失败只记日志，不改任务态
     */
    public void start(ArtifactTarget target, Runnable onInstalled) {
        if (isInstalled(target)) {
            return;
        }
        String unavailable = target.unavailableReason();
        if (unavailable != null) {
            throw new ClientException(target.displayName() + "暂不可下载: " + unavailable);
        }
        InstallTask fresh = new InstallTask(target.sizeBytes() == null ? 0L : target.sizeBytes());
        InstallTask current = tasks.compute(target.targetId(), (id, existing) ->
                existing != null && !existing.failed && !existing.cancelRequested.get() ? existing : fresh);
        if (current != fresh) {
            return;
        }
        fresh.future = executor.submit(() -> runPipeline(fresh, target, onInstalled));
    }

    /** 取消进行中的下载：先置取消位并摘除任务，再中断工作线程。 */
    public void cancel(String targetId) {
        InstallTask task = tasks.get(targetId);
        if (task == null) {
            return;
        }
        task.cancelRequested.set(true);
        tasks.remove(targetId, task);
        Future<?> future = task.future;
        if (future != null) {
            future.cancel(true);
        }
    }

    /** 卸载目标产物；下载中拒绝卸载。 */
    public void uninstall(String targetId, String displayName) {
        InstallTask task = tasks.get(targetId);
        if (task != null && !task.failed && !task.cancelRequested.get()) {
            throw new ClientException(displayName + "正在下载中，请先取消下载");
        }
        ReentrantLock lock = fileLock(targetId);
        lock.lock();
        try {
            tasks.remove(targetId);
            ArtifactDownloader.deleteRecursively(targetDir(targetId));
            deleteQuietly(rootDir.resolve(targetId + ".part"));
            deleteQuietly(rootDir.resolve(targetId + ".tmp"));
        } catch (IOException failure) {
            throw new ClientException("卸载 " + displayName + " 失败: " + failure.getMessage(), failure);
        } finally {
            lock.unlock();
        }
    }

    /** 清理无主 {@code .part} / {@code .tmp} 临时产物，并按清单的 prune 剔除已装目标里的无用文件。 */
    public void cleanupOrphans() {
        if (!Files.isDirectory(rootDir)) {
            return;
        }
        try (Stream<Path> children = Files.list(rootDir)) {
            for (Path child : children.toList()) {
                String name = child.getFileName().toString();
                if (name.endsWith(".part") || name.endsWith(".tmp")) {
                    deleteQuietly(child);
                }
            }
        } catch (IOException failure) {
            log.warn("[{}] 清理残留临时文件失败: dir={}, reason={}", label, rootDir, failure.getMessage());
        }
        pruneInstalled();
    }

    /** 停机时取消全部在途下载并释放线程池。 */
    public void shutdown() {
        tasks.values().forEach(task -> {
            task.cancelRequested.set(true);
            Future<?> future = task.future;
            if (future != null) {
                future.cancel(true);
            }
        });
        tasks.clear();
        executor.shutdownNow();
    }

    /** prune 是期望状态：早先装好的目录也按当前清单剔掉声明用不到的文件。 */
    private void pruneInstalled() {
        for (ArtifactTarget target : catalog.targets()) {
            ArtifactSpec artifact = target.artifact();
            if (artifact == null || artifact.prune().isEmpty() || !isInstalled(target)) {
                continue;
            }
            Path dir = targetDir(target.targetId());
            for (String relative : artifact.prune()) {
                deleteQuietly(dir.resolve(relative).normalize());
            }
        }
    }

    private void runPipeline(InstallTask task, ArtifactTarget target, Runnable onInstalled) {
        try {
            ReentrantLock lock = fileLock(target.targetId());
            lock.lock();
            try {
                if (isCancelled(task)) {
                    return;
                }
                if (!isInstalled(target)) {
                    ArtifactDownloader.DownloadSpec spec = new ArtifactDownloader.DownloadSpec(
                            target.targetId(), target.artifact(), target.sizeBytes(), rootDir);
                    downloader.downloadAndInstall(spec, () -> isCancelled(task), (downloaded, total) ->
                            task.updateProgress(downloaded, total > 0 ? total : task.totalBytes));
                }
            } finally {
                if (isCancelled(task)) {
                    deleteQuietly(rootDir.resolve(target.targetId() + ".part"));
                    deleteQuietly(rootDir.resolve(target.targetId() + ".tmp"));
                }
                lock.unlock();
            }
            if (isCancelled(task)) {
                return;
            }
            tasks.remove(target.targetId(), task);
            runInstalledCallback(target, onInstalled);
        } catch (CancellationException | InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            tasks.remove(target.targetId(), task);
        } catch (Exception failure) {
            if (isCancelled(task)) {
                tasks.remove(target.targetId(), task);
                return;
            }
            log.warn("[{}] 下载失败: target={}, reason={}", label, target.targetId(), failure.getMessage());
            task.failed = true;
            task.error = failure.getMessage() == null || failure.getMessage().isBlank()
                    ? target.displayName() + "下载失败，请检查网络后重试" : failure.getMessage();
        }
    }

    private void runInstalledCallback(ArtifactTarget target, Runnable onInstalled) {
        if (onInstalled == null) {
            return;
        }
        try {
            onInstalled.run();
        } catch (RuntimeException callbackError) {
            log.warn("[{}] 安装完成回调失败: target={}, reason={}",
                    label, target.targetId(), callbackError.getMessage());
        }
    }

    private ReentrantLock fileLock(String targetId) {
        return fileLocks.computeIfAbsent(targetId, ignored -> new ReentrantLock());
    }

    private static boolean isCancelled(InstallTask task) {
        return task.cancelRequested.get() || Thread.currentThread().isInterrupted();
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

    private static long directorySize(Path directory) {
        if (!Files.isDirectory(directory)) {
            return 0L;
        }
        try (Stream<Path> paths = Files.walk(directory)) {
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

    private void deleteQuietly(Path target) {
        try {
            ArtifactDownloader.deleteRecursively(target);
        } catch (IOException failure) {
            log.warn("[{}] 清理临时产物失败: path={}, reason={}", label, target, failure.getMessage());
        }
    }

    /** 单个目标的下载任务态。 */
    private static final class InstallTask {
        final AtomicBoolean cancelRequested = new AtomicBoolean(false);
        volatile int percent;
        volatile long downloadedBytes;
        volatile long totalBytes;
        volatile boolean failed;
        volatile String error;
        volatile Future<?> future;

        InstallTask(long totalBytes) {
            this.totalBytes = totalBytes;
        }

        void updateProgress(long downloaded, long total) {
            this.downloadedBytes = downloaded;
            this.totalBytes = total;
            this.percent = calcPercent(downloaded, total);
        }

        private static int calcPercent(long downloaded, long total) {
            if (total <= 0) {
                return 0;
            }
            return (int) Math.min(99L, Math.max(0L, downloaded * 100L / total));
        }
    }
}
