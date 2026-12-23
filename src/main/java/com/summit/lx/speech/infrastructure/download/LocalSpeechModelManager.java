package com.summit.lx.speech.infrastructure.download;

import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.artifact.ArtifactDownloader;
import com.summit.lx.shared.artifact.ArtifactSpec;
import com.summit.lx.shared.storage.DataDirectoryRoot;
import com.summit.lx.shared.storage.StorageLayout;
import com.summit.lx.speech.domain.model.SpeechModelManifest;
import com.summit.lx.speech.domain.model.SpeechModelManifest.InstallStatus;
import com.summit.lx.speech.infrastructure.catalog.ClasspathSpeechModelCatalog;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Stream;

/**
 * 本地语音模型与推理运行时的下载状态机和落盘管理器。
 *
 * <p>状态完全由「磁盘实物 + 内存下载任务」推导，不落库、不维护第二份真源。
 * 取消时先置任务态再中断，并在持锁的 {@code finally} 内删除 {@code .part}/{@code .tmp}，
 * 避免旧任务的清理误删新任务的产物。</p>
 *
 * <p>推理运行时与模型是两条独立生命周期：装哪个模型都不顺带装运行时，
 * 运行时由 {@link #startRuntimeDownload()} / {@link #uninstallRuntime()} 单独装卸，
 * 装好之后所有本地模型共用同一份。</p>
 */
@Component
@Slf4j
public class LocalSpeechModelManager {

    /** 运行时在 {@code speech-models/} 下的固定目录名。 */
    public static final String RUNTIME_DIR_NAME = "_runtime";

    private final ClasspathSpeechModelCatalog catalog;
    private final ArtifactDownloader downloader;
    private final Path rootDir;

    /** 模型级进行中/最近失败的任务状态（键 = modelId）。 */
    private final ConcurrentHashMap<String, ModelDownloadTask> modelTasks = new ConcurrentHashMap<>();
    /** 独立的运行时下载任务。 */
    private final AtomicReference<RuntimeDownloadTask> runtimeTask = new AtomicReference<>();
    /** 目标级文件锁：保护 .part / .tmp / 最终目录的写删串行化。 */
    private final ConcurrentHashMap<String, ReentrantLock> fileLocks = new ConcurrentHashMap<>();
    private final ExecutorService executor = Executors.newCachedThreadPool(
            Thread.ofPlatform().daemon().name("speech-model-dl-", 0).factory());

    public LocalSpeechModelManager(
            ClasspathSpeechModelCatalog catalog,
            ArtifactDownloader downloader,
            @Value("${lingxi.data.dir}") String dataDir) {
        this.catalog = catalog;
        this.downloader = downloader;
        this.rootDir = StorageLayout.of(dataDir).root(DataDirectoryRoot.SPEECH_MODELS);
    }

    /** 进度快照（供服务层组装 VO，避免直接暴露内部任务对象）。 */
    public record TargetState(
            InstallStatus status,
            int percent,
            long downloadedBytes,
            long totalBytes,
            long diskBytes,
            String error
    ) {
    }

    private static final class ModelDownloadTask {
        final String modelId;
        final AtomicBoolean cancelRequested = new AtomicBoolean(false);
        volatile int percent;
        volatile long downloadedBytes;
        volatile long totalBytes;
        volatile boolean failed;
        volatile String error;
        volatile Future<?> future;

        ModelDownloadTask(String modelId, long totalBytes) {
            this.modelId = modelId;
            this.totalBytes = totalBytes;
        }
    }

    private static final class RuntimeDownloadTask {
        final AtomicBoolean cancelRequested = new AtomicBoolean(false);
        volatile int percent;
        volatile long downloadedBytes;
        volatile long totalBytes;
        volatile boolean failed;
        volatile String error;
        volatile Future<?> future;

        RuntimeDownloadTask(long totalBytes) {
            this.totalBytes = totalBytes;
        }
    }

    /** 应用启动就绪后异步清理无主临时产物并裁剪旧目录。 */
    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        Thread.ofVirtual().name("speech-model-cleanup").start(this::cleanupOrphans);
    }

    /** 清理无主 {@code .part} / {@code .tmp} 临时产物，并按清单的 prune 剔除已装目录里的无用大文件。 */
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
            log.warn("清理本地语音模型残留临时文件失败: dir={}, reason={}", rootDir, failure.getMessage());
        }
        pruneInstalledModels();
    }

    /** prune 是期望状态：早先装好的目录也按当前清单剔掉声明用不到的文件。 */
    private void pruneInstalledModels() {
        for (SpeechModelManifest.ModelSpec model : catalog.models()) {
            ArtifactSpec artifact = model.artifacts();
            if (artifact == null || artifact.prune().isEmpty()) {
                continue;
            }
            Path dir = modelDir(model.id());
            if (!hasRequiredFiles(dir, artifact)) {
                continue;
            }
            for (String relative : artifact.prune()) {
                deleteQuietly(dir.resolve(relative).normalize());
            }
        }
    }

    /** 停机时取消所有在途下载并释放线程池。 */
    @PreDestroy
    public void shutdown() {
        modelTasks.values().forEach(task -> {
            task.cancelRequested.set(true);
            Future<?> future = task.future;
            if (future != null) {
                future.cancel(true);
            }
        });
        modelTasks.clear();
        cancelRuntimeTask();
        executor.shutdownNow();
    }

    /** {@code speech-models/} 根目录路径。 */
    public Path rootDir() {
        return rootDir;
    }

    /** 指定模型的落盘目录路径。 */
    public Path modelDir(String modelId) {
        return rootDir.resolve(modelId);
    }

    /** 运行时落盘目录路径。 */
    public Path runtimeDir() {
        return rootDir.resolve(RUNTIME_DIR_NAME);
    }

    /** 仅凭磁盘实物判断模型必备文件是否齐全。 */
    public boolean isModelInstalled(String modelId) {
        return catalog.findModel(modelId)
                .map(model -> hasRequiredFiles(modelDir(model.id()), model.artifacts()))
                .orElse(false);
    }

    /** 仅凭磁盘实物判断当前平台运行时必备文件是否齐全。 */
    public boolean isRuntimeInstalled() {
        return catalog.runtimeForCurrentPlatform()
                .map(runtime -> hasRequiredFiles(runtimeDir(), runtime.artifacts()))
                .orElse(false);
    }

    /** 读取模型当前状态快照。 */
    public TargetState modelState(SpeechModelManifest.ModelSpec model) {
        if (hasRequiredFiles(modelDir(model.id()), model.artifacts())) {
            long diskBytes = directorySize(modelDir(model.id()));
            return new TargetState(InstallStatus.INSTALLED, 100, diskBytes, diskBytes, diskBytes, null);
        }
        ModelDownloadTask task = modelTasks.get(model.id());
        if (task != null) {
            if (task.failed) {
                return new TargetState(InstallStatus.FAILED, task.percent, task.downloadedBytes,
                        task.totalBytes, 0L, task.error);
            }
            return new TargetState(InstallStatus.DOWNLOADING, task.percent, task.downloadedBytes,
                    task.totalBytes, 0L, null);
        }
        long expected = model.sizeBytes() == null ? 0L : model.sizeBytes();
        return new TargetState(InstallStatus.NOT_INSTALLED, 0, 0L, expected, 0L, null);
    }

    /** 读取当前平台运行时状态快照。 */
    public TargetState runtimeState() {
        if (isRuntimeInstalled()) {
            long diskBytes = directorySize(runtimeDir());
            return new TargetState(InstallStatus.INSTALLED, 100, diskBytes, diskBytes, diskBytes, null);
        }
        RuntimeDownloadTask task = runtimeTask.get();
        if (task != null) {
            if (task.failed) {
                return new TargetState(InstallStatus.FAILED, task.percent, task.downloadedBytes,
                        task.totalBytes, 0L, task.error);
            }
            return new TargetState(InstallStatus.DOWNLOADING, task.percent, task.downloadedBytes,
                    task.totalBytes, 0L, null);
        }
        long expected = catalog.runtimeForCurrentPlatform()
                .map(SpeechModelManifest.PlatformRuntimeSpec::sizeBytes)
                .orElse(0L);
        return new TargetState(InstallStatus.NOT_INSTALLED, 0, 0L, expected, 0L, null);
    }

    /**
     * 启动模型下载；不牵动推理运行时 —— 运行时缺失时模型照样能下，识别前再单独装运行时。
     *
     * <p>下载中重入为幂等无操作；模型已安装时直接返回。</p>
     */
    public void startDownload(String modelId, Runnable onModelInstalled) {
        SpeechModelManifest.ModelSpec model = catalog.findModel(modelId)
                .orElseThrow(() -> new ClientException("未找到本地语音模型: " + modelId));
        String modelUnavailable = model.artifacts() == null ? "清单缺少模型制品信息" : model.artifacts().unavailableReason();
        if (modelUnavailable != null) {
            throw new ClientException("该模型暂不可下载: " + modelUnavailable);
        }
        if (hasRequiredFiles(modelDir(model.id()), model.artifacts())) {
            return;
        }
        ModelDownloadTask existing = modelTasks.get(modelId);
        if (existing != null && !existing.failed && !existing.cancelRequested.get()) {
            return;
        }
        long expectedBytes = model.sizeBytes() == null ? 0L : model.sizeBytes();
        ModelDownloadTask task = new ModelDownloadTask(modelId, expectedBytes);
        if (existing != null && existing.failed) {
            modelTasks.replace(modelId, existing, task);
        } else {
            ModelDownloadTask raced = modelTasks.putIfAbsent(modelId, task);
            if (raced != null && !raced.failed && !raced.cancelRequested.get()) {
                return;
            }
            if (raced != null) {
                modelTasks.put(modelId, task);
            }
        }
        task.future = executor.submit(() -> runModelPipeline(task, model, onModelInstalled));
    }

    /**
     * 取消指定模型的下载任务：先置任务态并摘除注册表，再中断工作线程。
     *
     * <p>临时文件的删除延迟到工作线程的 {@code finally}（持目标锁执行）中完成，
     * 杜绝取消线程与新建任务之间的删除竞态。</p>
     */
    public void cancelDownload(String modelId) {
        ModelDownloadTask task = modelTasks.get(modelId);
        if (task == null) {
            return;
        }
        task.cancelRequested.set(true);
        modelTasks.remove(modelId, task);
        Future<?> future = task.future;
        if (future != null) {
            future.cancel(true);
        }
    }

    /**
     * 启动当前平台推理运行时的下载；已安装或下载中为幂等无操作。
     */
    public void startRuntimeDownload() {
        if (isRuntimeInstalled()) {
            return;
        }
        SpeechModelManifest.PlatformRuntimeSpec runtimeSpec = catalog.runtimeForCurrentPlatform()
                .orElseThrow(() -> new ClientException("当前平台暂未提供本地推理运行时: " + catalog.currentPlatformId()));
        String unavailable = runtimeSpec.artifacts() == null
                ? "清单缺少运行时制品信息" : runtimeSpec.artifacts().unavailableReason();
        if (unavailable != null) {
            throw new ClientException("本地推理运行时暂不可下载: " + unavailable);
        }
        RuntimeDownloadTask existing = runtimeTask.get();
        if (existing != null && !existing.failed && !existing.cancelRequested.get()) {
            return;
        }
        long total = runtimeSpec.sizeBytes() == null ? 0L : runtimeSpec.sizeBytes();
        RuntimeDownloadTask task = new RuntimeDownloadTask(total);
        if (!runtimeTask.compareAndSet(existing, task)) {
            return;
        }
        task.future = executor.submit(() -> runRuntimeDownload(task, runtimeSpec));
    }

    /** 取消进行中的运行时下载。 */
    public void cancelRuntimeDownload() {
        cancelRuntimeTask();
    }

    /** 卸载当前平台的推理运行时；模型文件不受影响。下载中拒绝卸载。 */
    public void uninstallRuntime() {
        RuntimeDownloadTask task = runtimeTask.get();
        if (task != null && !task.failed && !task.cancelRequested.get()) {
            throw new ClientException("推理运行时正在下载中，请先取消下载");
        }
        ReentrantLock lock = fileLock(RUNTIME_DIR_NAME);
        lock.lock();
        try {
            runtimeTask.set(null);
            ArtifactDownloader.deleteRecursively(runtimeDir());
            deleteQuietly(rootDir.resolve(RUNTIME_DIR_NAME + ".part"));
            deleteQuietly(rootDir.resolve(RUNTIME_DIR_NAME + ".tmp"));
        } catch (IOException failure) {
            throw new ClientException("卸载推理运行时失败: " + failure.getMessage(), failure);
        } finally {
            lock.unlock();
        }
    }

    /** 删除已安装模型目录及关联临时文件。 */
    public void deleteModel(String modelId) {
        ModelDownloadTask task = modelTasks.get(modelId);
        if (task != null && !task.failed && !task.cancelRequested.get()) {
            throw new ClientException("模型正在下载中，请先取消下载");
        }
        ReentrantLock lock = fileLock(modelId);
        lock.lock();
        try {
            modelTasks.remove(modelId);
            ArtifactDownloader.deleteRecursively(modelDir(modelId));
            deleteQuietly(rootDir.resolve(modelId + ".part"));
            deleteQuietly(rootDir.resolve(modelId + ".tmp"));
        } catch (IOException failure) {
            throw new ClientException("删除本地语音模型失败: " + failure.getMessage(), failure);
        } finally {
            lock.unlock();
        }
    }

    private void runModelPipeline(ModelDownloadTask task,
                                  SpeechModelManifest.ModelSpec model,
                                  Runnable onModelInstalled) {
        try {
            ReentrantLock lock = fileLock(model.id());
            lock.lock();
            try {
                if (isCancelled(task)) {
                    return;
                }
                if (!hasRequiredFiles(modelDir(model.id()), model.artifacts())) {
                    ArtifactDownloader.DownloadSpec spec = new ArtifactDownloader.DownloadSpec(
                            model.id(), model.artifacts(), model.sizeBytes(), rootDir);
                    downloader.downloadAndInstall(spec, () -> isCancelled(task), (downloaded, total) ->
                            updateTaskProgress(task, downloaded, total > 0 ? total : task.totalBytes));
                }
            } finally {
                if (isCancelled(task)) {
                    deleteQuietly(rootDir.resolve(model.id() + ".part"));
                    deleteQuietly(rootDir.resolve(model.id() + ".tmp"));
                }
                lock.unlock();
            }
            if (isCancelled(task)) {
                return;
            }
            modelTasks.remove(model.id(), task);
            if (onModelInstalled != null) {
                try {
                    onModelInstalled.run();
                } catch (RuntimeException callbackError) {
                    log.warn("模型安装完成回调失败: modelId={}, reason={}",
                            model.id(), callbackError.getMessage());
                }
            }
        } catch (CancellationException | InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            modelTasks.remove(model.id(), task);
        } catch (Exception failure) {
            if (isCancelled(task)) {
                modelTasks.remove(model.id(), task);
                return;
            }
            log.warn("下载本地语音模型失败: modelId={}, reason={}", model.id(), failure.getMessage());
            task.failed = true;
            task.error = failure.getMessage() == null || failure.getMessage().isBlank()
                    ? "下载失败，请检查网络后重试" : failure.getMessage();
        }
    }

    private void runRuntimeDownload(RuntimeDownloadTask task,
                                    SpeechModelManifest.PlatformRuntimeSpec runtimeSpec) {
        ReentrantLock lock = fileLock(RUNTIME_DIR_NAME);
        lock.lock();
        try {
            if (isCancelled(task)) {
                return;
            }
            if (!isRuntimeInstalled()) {
                ArtifactDownloader.DownloadSpec spec = new ArtifactDownloader.DownloadSpec(
                        RUNTIME_DIR_NAME, runtimeSpec.artifacts(), runtimeSpec.sizeBytes(), rootDir);
                downloader.downloadAndInstall(spec, () -> isCancelled(task), (downloaded, total) -> {
                    task.downloadedBytes = downloaded;
                    task.totalBytes = total > 0 ? total : task.totalBytes;
                    task.percent = calcPercent(downloaded, task.totalBytes);
                });
            }
            runtimeTask.compareAndSet(task, null);
        } catch (CancellationException | InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            runtimeTask.compareAndSet(task, null);
        } catch (Exception failure) {
            if (isCancelled(task)) {
                runtimeTask.compareAndSet(task, null);
                return;
            }
            log.warn("下载本地推理运行时失败: reason={}", failure.getMessage());
            task.failed = true;
            task.error = failure.getMessage() == null || failure.getMessage().isBlank()
                    ? "推理运行时下载失败，请检查网络后重试" : failure.getMessage();
        } finally {
            if (isCancelled(task)) {
                deleteQuietly(rootDir.resolve(RUNTIME_DIR_NAME + ".part"));
                deleteQuietly(rootDir.resolve(RUNTIME_DIR_NAME + ".tmp"));
            }
            lock.unlock();
        }
    }

    private void cancelRuntimeTask() {
        RuntimeDownloadTask task = runtimeTask.get();
        if (task == null) {
            return;
        }
        task.cancelRequested.set(true);
        runtimeTask.compareAndSet(task, null);
        Future<?> future = task.future;
        if (future != null) {
            future.cancel(true);
        }
    }

    private boolean isCancelled(ModelDownloadTask task) {
        return task.cancelRequested.get() || Thread.currentThread().isInterrupted();
    }

    private boolean isCancelled(RuntimeDownloadTask task) {
        return task.cancelRequested.get() || Thread.currentThread().isInterrupted();
    }

    private ReentrantLock fileLock(String targetId) {
        return fileLocks.computeIfAbsent(targetId, ignored -> new ReentrantLock());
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

    private static void updateTaskProgress(ModelDownloadTask task, long downloaded, long total) {
        task.downloadedBytes = downloaded;
        task.totalBytes = total;
        task.percent = calcPercent(downloaded, total);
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
        long[] total = {0L};
        try {
            Files.walkFileTree(directory, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (attrs.isRegularFile()) {
                        total[0] += attrs.size();
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException exc) {
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException ignored) {
            return total[0];
        }
        return total[0];
    }

    private static void deleteQuietly(Path target) {
        try {
            ArtifactDownloader.deleteRecursively(target);
        } catch (IOException failure) {
            log.warn("清理本地语音临时文件失败: path={}, reason={}", target, failure.getMessage());
        }
    }
}
