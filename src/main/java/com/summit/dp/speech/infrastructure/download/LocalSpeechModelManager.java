package com.summit.dp.speech.infrastructure.download;

import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.storage.DataDirectoryRoot;
import com.summit.dp.shared.storage.StorageLayout;
import com.summit.dp.speech.domain.model.SpeechModelManifest;
import com.summit.dp.speech.domain.model.SpeechModelManifest.InstallStatus;
import com.summit.dp.speech.infrastructure.catalog.ClasspathSpeechModelCatalog;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Stream;

/**
 * 本地语音模型与运行时下载状态机和落盘管理器。
 *
 * <p>状态完全由「磁盘实物 + 内存下载任务」推导，不落库、不维护第二份真源。
 * 取消时先置任务态再中断，并在持锁的 {@code finally} 内删除 {@code .part}/{@code .tmp}，
 * 避免旧任务的清理误删新任务的产物。</p>
 */
@Component
@Slf4j
public class LocalSpeechModelManager {

    /** 运行时在 {@code speech-models/} 下的固定目录名。 */
    public static final String RUNTIME_DIR_NAME = "_runtime";

    private final ClasspathSpeechModelCatalog catalog;
    private final SpeechArtifactDownloader downloader;
    private final Path rootDir;

    /** 模型级进行中/最近失败的任务状态（键 = modelId）。 */
    private final ConcurrentHashMap<String, ModelDownloadTask> modelTasks = new ConcurrentHashMap<>();
    /** 共享的运行时下载任务：并发下载多个模型时复用同一次运行时安装，避免互相踩写。 */
    private final AtomicReference<RuntimeDownloadTask> runtimeTask = new AtomicReference<>();
    /** 目标级文件锁：保护 .part / .tmp / 最终目录的写删串行化。 */
    private final ConcurrentHashMap<String, ReentrantLock> fileLocks = new ConcurrentHashMap<>();
    private final ExecutorService executor = Executors.newCachedThreadPool(
            Thread.ofPlatform().daemon().name("speech-model-dl-", 0).factory());

    public LocalSpeechModelManager(
            ClasspathSpeechModelCatalog catalog,
            SpeechArtifactDownloader downloader,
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
            String error,
            String stage
    ) {
    }

    private static final class ModelDownloadTask {
        final String modelId;
        final AtomicBoolean cancelRequested = new AtomicBoolean(false);
        volatile String stage = "MODEL";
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
        final Set<String> waiters = ConcurrentHashMap.newKeySet();
        final AtomicBoolean cancelRequested = new AtomicBoolean(false);
        final CompletableFuture<Void> completion = new CompletableFuture<>();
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

    /** 应用启动时清理无主 {@code .part} / {@code .tmp} 临时产物。 */
    @PostConstruct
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
        RuntimeDownloadTask rt = runtimeTask.getAndSet(null);
        if (rt != null) {
            rt.cancelRequested.set(true);
            Future<?> future = rt.future;
            if (future != null) {
                future.cancel(true);
            }
            rt.completion.cancel(true);
        }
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
            return new TargetState(InstallStatus.INSTALLED, 100, diskBytes, diskBytes, diskBytes, null, null);
        }
        ModelDownloadTask task = modelTasks.get(model.id());
        if (task != null) {
            if (task.failed) {
                return new TargetState(InstallStatus.FAILED, task.percent, task.downloadedBytes,
                        task.totalBytes, 0L, task.error, null);
            }
            return new TargetState(InstallStatus.DOWNLOADING, task.percent, task.downloadedBytes,
                    task.totalBytes, 0L, null, task.stage);
        }
        long expected = model.sizeBytes() == null ? 0L : model.sizeBytes();
        return new TargetState(InstallStatus.NOT_INSTALLED, 0, 0L, expected, 0L, null, null);
    }

    /** 读取当前平台运行时状态快照。 */
    public TargetState runtimeState() {
        if (isRuntimeInstalled()) {
            long diskBytes = directorySize(runtimeDir());
            return new TargetState(InstallStatus.INSTALLED, 100, diskBytes, diskBytes, diskBytes, null, null);
        }
        RuntimeDownloadTask rt = runtimeTask.get();
        if (rt != null) {
            if (rt.failed) {
                return new TargetState(InstallStatus.FAILED, rt.percent, rt.downloadedBytes,
                        rt.totalBytes, 0L, rt.error, "RUNTIME");
            }
            return new TargetState(InstallStatus.DOWNLOADING, rt.percent, rt.downloadedBytes,
                    rt.totalBytes, 0L, null, "RUNTIME");
        }
        long expected = catalog.runtimeForCurrentPlatform()
                .map(SpeechModelManifest.PlatformRuntimeSpec::sizeBytes)
                .orElse(0L);
        return new TargetState(InstallStatus.NOT_INSTALLED, 0, 0L, expected, 0L, null, null);
    }

    /**
     * 启动模型下载；若缺少运行时则先自动串联下载运行时。
     *
     * <p>下载中重入为幂等无操作；模型与运行时均已安装时直接返回。</p>
     */
    public void startDownload(String modelId, Runnable onModelInstalled) {
        SpeechModelManifest.ModelSpec model = catalog.findModel(modelId)
                .orElseThrow(() -> new ClientException("未找到本地语音模型: " + modelId));
        String modelUnavailable = model.artifacts() == null ? "清单缺少模型制品信息" : model.artifacts().unavailableReason();
        if (modelUnavailable != null) {
            throw new ClientException("该模型暂不可下载: " + modelUnavailable);
        }
        boolean needRuntime = !isRuntimeInstalled();
        SpeechModelManifest.PlatformRuntimeSpec runtimeSpec = null;
        if (needRuntime) {
            runtimeSpec = catalog.runtimeForCurrentPlatform()
                    .orElseThrow(() -> new ClientException("当前平台暂未提供本地推理运行时: " + catalog.currentPlatformId()));
            String runtimeUnavailable = runtimeSpec.artifacts() == null
                    ? "清单缺少运行时制品信息" : runtimeSpec.artifacts().unavailableReason();
            if (runtimeUnavailable != null) {
                throw new ClientException("本地推理运行时暂不可下载: " + runtimeUnavailable);
            }
        }
        if (!needRuntime && hasRequiredFiles(modelDir(model.id()), model.artifacts())) {
            return;
        }
        ModelDownloadTask existing = modelTasks.get(modelId);
        if (existing != null && !existing.failed && !existing.cancelRequested.get()) {
            return;
        }
        long expectedModelBytes = model.sizeBytes() == null ? 0L : model.sizeBytes();
        long expectedRuntimeBytes = needRuntime && runtimeSpec.sizeBytes() != null ? runtimeSpec.sizeBytes() : 0L;
        ModelDownloadTask task = new ModelDownloadTask(modelId, expectedModelBytes + expectedRuntimeBytes);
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

        SpeechModelManifest.PlatformRuntimeSpec finalRuntimeSpec = runtimeSpec;
        task.future = executor.submit(() -> runModelPipeline(task, model, finalRuntimeSpec, onModelInstalled));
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
        RuntimeDownloadTask rt = runtimeTask.get();
        if (rt != null) {
            rt.waiters.remove(modelId);
            if (rt.waiters.isEmpty() && runtimeTask.compareAndSet(rt, null)) {
                rt.cancelRequested.set(true);
                Future<?> rtFuture = rt.future;
                if (rtFuture != null) {
                    rtFuture.cancel(true);
                }
            }
        }
    }

    /** 删除已安装模型目录及关联临时文件。调用方需先停掉引用该模型的推理进程。 */
    public void deleteModel(String modelId) {
        ModelDownloadTask task = modelTasks.get(modelId);
        if (task != null && !task.failed && !task.cancelRequested.get()) {
            throw new ClientException("模型正在下载中，请先取消下载");
        }
        ReentrantLock lock = fileLock(modelId);
        lock.lock();
        try {
            modelTasks.remove(modelId);
            SpeechArtifactDownloader.deleteRecursively(modelDir(modelId));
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
                                  SpeechModelManifest.PlatformRuntimeSpec runtimeSpec,
                                  Runnable onModelInstalled) {
        try {
            long runtimeOffset = 0L;
            if (runtimeSpec != null && !isRuntimeInstalled()) {
                task.stage = "RUNTIME";
                runtimeOffset = runtimeSpec.sizeBytes() == null ? 0L : runtimeSpec.sizeBytes();
                awaitRuntime(task, runtimeSpec, runtimeOffset);
            }
            if (isCancelled(task)) {
                return;
            }
            task.stage = "MODEL";
            long modelTotal = model.sizeBytes() == null ? 0L : model.sizeBytes();
            long combinedTotal = runtimeOffset + modelTotal;
            long baseOffset = runtimeOffset;
            ReentrantLock lock = fileLock(model.id());
            lock.lock();
            try {
                if (isCancelled(task)) {
                    return;
                }
                if (!hasRequiredFiles(modelDir(model.id()), model.artifacts())) {
                    SpeechArtifactDownloader.DownloadSpec spec = new SpeechArtifactDownloader.DownloadSpec(
                            model.id(), model.artifacts(), model.sizeBytes(), rootDir);
                    downloader.downloadAndInstall(spec, () -> isCancelled(task), (downloaded, total) -> {
                        long effectiveTotal = total > 0 ? baseOffset + total : combinedTotal;
                        updateTaskProgress(task, baseOffset + downloaded, effectiveTotal);
                    });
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

    private void awaitRuntime(ModelDownloadTask modelTask,
                              SpeechModelManifest.PlatformRuntimeSpec runtimeSpec,
                              long expectedRuntimeBytes) throws Exception {
        RuntimeDownloadTask rt = acquireRuntimeTask(modelTask.modelId, runtimeSpec);
        try {
            while (!rt.completion.isDone()) {
                if (isCancelled(modelTask)) {
                    throw new CancellationException("已取消等待运行时下载");
                }
                updateTaskProgress(modelTask, rt.downloadedBytes,
                        Math.max(modelTask.totalBytes, rt.totalBytes));
                Thread.sleep(150);
            }
            rt.completion.get();
            updateTaskProgress(modelTask, expectedRuntimeBytes, modelTask.totalBytes);
        } catch (ExecutionException wrapped) {
            Throwable cause = wrapped.getCause();
            if (cause instanceof Exception exception) {
                throw exception;
            }
            throw new IllegalStateException("下载推理运行时失败", cause);
        } finally {
            rt.waiters.remove(modelTask.modelId);
        }
    }

    private RuntimeDownloadTask acquireRuntimeTask(String modelId,
                                                   SpeechModelManifest.PlatformRuntimeSpec runtimeSpec) {
        while (true) {
            RuntimeDownloadTask current = runtimeTask.get();
            if (current != null && !current.failed && !current.cancelRequested.get()) {
                current.waiters.add(modelId);
                if (!current.cancelRequested.get()) {
                    return current;
                }
            }
            long total = runtimeSpec.sizeBytes() == null ? 0L : runtimeSpec.sizeBytes();
            RuntimeDownloadTask created = new RuntimeDownloadTask(total);
            created.waiters.add(modelId);
            if (runtimeTask.compareAndSet(current, created)) {
                created.future = executor.submit(() -> runRuntimeDownload(created, runtimeSpec));
                return created;
            }
        }
    }

    private void runRuntimeDownload(RuntimeDownloadTask rt, SpeechModelManifest.PlatformRuntimeSpec runtimeSpec) {
        ReentrantLock lock = fileLock(RUNTIME_DIR_NAME);
        lock.lock();
        try {
            if (isRuntimeCancelled(rt)) {
                rt.completion.cancel(true);
                return;
            }
            if (!isRuntimeInstalled()) {
                SpeechArtifactDownloader.DownloadSpec spec = new SpeechArtifactDownloader.DownloadSpec(
                        RUNTIME_DIR_NAME, runtimeSpec.artifacts(), runtimeSpec.sizeBytes(), rootDir);
                downloader.downloadAndInstall(spec, () -> isRuntimeCancelled(rt), (downloaded, total) -> {
                    rt.downloadedBytes = downloaded;
                    rt.totalBytes = total > 0 ? total : rt.totalBytes;
                    rt.percent = calcPercent(downloaded, rt.totalBytes);
                });
            }
            runtimeTask.compareAndSet(rt, null);
            rt.completion.complete(null);
        } catch (CancellationException | InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            runtimeTask.compareAndSet(rt, null);
            rt.completion.cancel(true);
        } catch (Exception failure) {
            if (isRuntimeCancelled(rt)) {
                runtimeTask.compareAndSet(rt, null);
                rt.completion.cancel(true);
                return;
            }
            log.warn("下载本地推理运行时失败: reason={}", failure.getMessage());
            rt.failed = true;
            rt.error = failure.getMessage() == null || failure.getMessage().isBlank()
                    ? "推理运行时下载失败，请检查网络后重试" : failure.getMessage();
            rt.completion.completeExceptionally(failure);
        } finally {
            if (isRuntimeCancelled(rt)) {
                deleteQuietly(rootDir.resolve(RUNTIME_DIR_NAME + ".part"));
                deleteQuietly(rootDir.resolve(RUNTIME_DIR_NAME + ".tmp"));
            }
            lock.unlock();
        }
    }

    private boolean isCancelled(ModelDownloadTask task) {
        return task.cancelRequested.get() || Thread.currentThread().isInterrupted();
    }

    private boolean isRuntimeCancelled(RuntimeDownloadTask task) {
        return task.cancelRequested.get() || Thread.currentThread().isInterrupted();
    }

    private ReentrantLock fileLock(String targetId) {
        return fileLocks.computeIfAbsent(targetId, ignored -> new ReentrantLock());
    }

    private static boolean hasRequiredFiles(Path directory, SpeechModelManifest.ArtifactSpec artifact) {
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
            SpeechArtifactDownloader.deleteRecursively(target);
        } catch (IOException failure) {
            log.warn("清理本地语音临时文件失败: path={}, reason={}", target, failure.getMessage());
        }
    }
}
