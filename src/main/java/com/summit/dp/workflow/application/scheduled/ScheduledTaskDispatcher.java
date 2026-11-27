package com.summit.dp.workflow.application.scheduled;

import cn.hutool.core.codec.Base64;
import cn.hutool.core.util.IdUtil;
import com.summit.core.agent.Image;
import com.summit.dp.session.application.service.SessionService;
import com.summit.dp.shared.model.WorkspaceType;
import com.summit.dp.shared.vo.SessionVO;
import com.summit.dp.workflow.application.chat.ChatCommand;
import com.summit.dp.workflow.application.chat.ExecutionOverrides;
import com.summit.dp.workflow.application.chat.PreparedChatExecutor;
import com.summit.dp.workflow.application.chat.RequestPreparer;
import com.summit.dp.workflow.application.chat.RuntimeContext;
import com.summit.dp.workflow.domain.scheduled.model.ScheduledTask;
import com.summit.dp.workflow.domain.scheduled.model.ScheduledTaskAttachment;
import com.summit.dp.workflow.domain.scheduled.repo.ScheduledTaskRepository;
import com.summit.dp.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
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
 * 定时任务扫描与异步派发器。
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
    private final ScheduledTaskAttachmentStore attachmentStore;
    private final ScheduledTaskSettlementService settlementService;
    private final ScheduledTaskExecutionTracker tracker;
    private final SessionService sessionService;
    private final RequestPreparer requestPreparer;
    private final PreparedChatExecutor chatExecutor;
    private final SessionExecutionRegistry sessionExecutionRegistry;

    private final Set<Long> dispatching = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean started = new AtomicBoolean(false);
    private final ScheduledExecutorService scanner = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("scheduled-task-scan").factory());
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();

    /** 由启动收口监听器在清理遗留 RUNNING 行后调用；幂等。 */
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
            dispatchOne(task);
        } catch (RuntimeException failure) {
            log.error("派发定时任务发生未预期异常: taskId={}", task.getId(), failure);
        } finally {
            dispatching.remove(task.getId());
        }
    }

    private void dispatchOne(ScheduledTask task) {
        Instant now = Instant.now();
        SessionVO session;
        try {
            String sessionTitle = buildSessionTitle(task);
            session = sessionService.createScheduledSession(task.getId(), sessionTitle, task.getWorkspaceId()).getData();
            if (session == null || session.getId() == null) {
                throw new IllegalStateException("创建定时任务会话失败");
            }
        } catch (RuntimeException | LinkageError preClaimFailure) {
            settlementService.recordPreClaimFailure(task.getId(), preClaimFailure.getMessage(), Instant.now());
            log.warn("定时任务创建会话失败: taskId={}", task.getId(), preClaimFailure);
            return;
        }

        long sessionId = session.getId();
        long executionId = IdUtil.getSnowflakeNextId();
        String executionIdText = Long.toString(executionId);

        // 先占库再开跑：抢占失败说明任务已被暂停、编辑或已由其他线程领走，清理刚才创建的空会话。
        if (!repository.claimForRun(task.getId(), executionId, sessionId, now, now)) {
            try {
                sessionService.del(sessionId);
            } catch (RuntimeException cleanupFailure) {
                log.debug("清理未抢占的定时任务空会话失败: sessionId={}", sessionId, cleanupFailure);
            }
            return;
        }
        tracker.register(executionIdText, task.getId());
        settlementService.notifyStarted(task, executionId, sessionId, now);

        boolean rootRegistered = false;
        try {
            List<Image> images = loadImages(task);
            ChatCommand command = new ChatCommand(
                    task.getInputText(),
                    sessionId,
                    task.getModelId(),
                    task.getWorkspaceId(),
                    null,
                    task.getAgentId(),
                    false,
                    List.of(),
                    List.of(),
                    "sched:" + task.getId() + ":" + executionIdText
            );
            ExecutionOverrides overrides = new ExecutionOverrides(
                    task.getPermissionMode(),
                    task.getWorkspaceId() != null ? WorkspaceType.LOCAL : WorkspaceType.NONE,
                    true,
                    task.getId()
            );
            RuntimeContext context = requestPreparer.prepareForScheduled(command, images, overrides, executionIdText);
            sessionExecutionRegistry.beginRoot(sessionId, executionIdText);
            rootRegistered = true;

            RuntimeContext committed = chatExecutor.admit(context, command.commandId());
            chatExecutor.submitAsync(committed);
        } catch (RuntimeException | LinkageError failure) {
            if (rootRegistered) {
                sessionExecutionRegistry.finishRoot(sessionId, executionIdText);
            }
            settlementService.settleFailure(task.getId(), executionId, failure.getMessage(), Instant.now());
            log.warn("定时任务受理或提交执行失败: taskId={}, sessionId={}, executionId={}",
                    task.getId(), sessionId, executionId, failure);
        }
    }

    private List<Image> loadImages(ScheduledTask task) {
        List<ScheduledTaskAttachment> stored = task.getAttachments();
        if (stored == null || stored.isEmpty()) {
            return List.of();
        }
        List<Image> images = new ArrayList<>(stored.size());
        for (ScheduledTaskAttachment attachment : stored) {
            images.add(Image.from(Base64.encode(attachmentStore.read(attachment)), attachment.mime()));
        }
        return images;
    }

    private static String buildSessionTitle(ScheduledTask task) {
        String base = (task.getTitle() != null && !task.getTitle().isBlank())
                ? task.getTitle().strip()
                : task.getInputText().strip();
        String prefix = "[定时] ";
        int maxBase = 25 - prefix.length();
        return prefix + (base.length() <= maxBase ? base : base.substring(0, maxBase));
    }

    @PreDestroy
    void close() {
        scanner.shutdownNow();
        workers.shutdownNow();
    }
}
