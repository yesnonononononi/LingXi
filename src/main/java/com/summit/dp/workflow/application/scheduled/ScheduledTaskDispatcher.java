package com.summit.dp.workflow.application.scheduled;

import com.summit.dp.workflow.domain.scheduled.model.ScheduledTask;
import com.summit.dp.workflow.domain.scheduled.repo.ScheduledTaskRepository;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 定时任务扫描器：只负责「谁到期了」与「同一任务不许并发起跑」，跑一轮的编排交给
 * {@link ScheduledTaskRunLauncher}。
 *
 * <p>采用独立单线程 daemon 扫描器定期拉取到期任务 + 虚拟线程派发执行，
 * 不占用 Spring 默认 {@code @Scheduled} 单线程池。调度器必须在启动收口
 * （{@code ScheduledTaskStartupReaper}）完成后显式启动，避免重启瞬间与收尸逻辑竞态。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ScheduledTaskDispatcher {

    private static final int SCAN_BATCH_LIMIT = 20;
    private static final long SCAN_INTERVAL_SECONDS = 5L;

    private final ScheduledTaskRepository repository;
    private final ScheduledTaskRunLauncher launcher;

    private final Set<Long> dispatching = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean started = new AtomicBoolean(false);
    private final ScheduledExecutorService scanner = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("scheduled-task-scan").factory());
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();

    /** 由启动收口监听器在清理遗留在执行中的任务后调用；幂等。 */
    public void startScheduler() {
        if (started.compareAndSet(false, true)) {
            scanner.scheduleWithFixedDelay(this::scan, 1L, SCAN_INTERVAL_SECONDS, TimeUnit.SECONDS);
            log.info("定时任务调度器已启动: intervalSeconds={}", SCAN_INTERVAL_SECONDS);
        }
    }

    void scan() {
        try {
            Instant now = Instant.now();
            List<ScheduledTask> dueTasks = repository.findDue(now, SCAN_BATCH_LIMIT);
            for (ScheduledTask task : dueTasks) {
                if (!dispatching.add(task.getId())) {
                    continue;
                }
                try {
                    workers.execute(() -> dispatchSafely(task));
                } catch (RejectedExecutionException stopping) {
                    dispatching.remove(task.getId());
                    if (!workers.isShutdown()) {
                        log.warn("提交定时任务派发失败: taskId={}", task.getId(), stopping);
                    }
                }
            }
        } catch (RuntimeException failure) {
            log.error("定时任务扫表异常（下一周期继续）", failure);
        }
    }

    private void dispatchSafely(ScheduledTask task) {
        try {
            launcher.launch(task);
        } catch (RuntimeException failure) {
            log.error("派发定时任务发生未预期异常: taskId={}", task.getId(), failure);
        } finally {
            dispatching.remove(task.getId());
        }
    }

    @PreDestroy
    void close() {
        scanner.shutdownNow();
        workers.shutdownNow();
    }
}
