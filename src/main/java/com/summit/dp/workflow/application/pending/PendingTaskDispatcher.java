package com.summit.dp.workflow.application.pending;

import com.summit.dp.execution.application.service.ExecutionQueryService;
import com.summit.dp.execution.domain.model.ExecutionStatus;
import com.summit.dp.session.application.service.SessionTreeDeleted;
import com.summit.dp.session.domain.model.MessageAttachment;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.repo.SessionRepository;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.turn.application.service.ChatTurnService;
import com.summit.dp.workflow.application.chat.ChatCommand;
import com.summit.dp.workflow.application.chat.PreparedChatExecutor;
import com.summit.dp.workflow.application.chat.RequestPreparer;
import com.summit.dp.workflow.application.chat.RuntimeContext;
import com.summit.dp.workflow.application.lifecycle.RootAdmission;
import com.summit.dp.workflow.domain.pending.model.PendingTask;
import com.summit.dp.workflow.infrastructure.lifecycle.ExecutionCoordination;
import com.summit.dp.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.*;

/**
 * 待发送任务的接力派发：轮次结束事件为主，500ms 扫描只作兜底。
 *
 * <p>图片与文档附件在入队时均已存入会话附件目录，派发只需经 {@link ChatCommand} 传递附件标识，
 * 提交后原件由消息附件继续持有以支持展示、打开与重发复用。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PendingTaskDispatcher {

    private final PendingTaskService pendingTasks;
    private final PendingTaskAdmission admission;
    private final RequestPreparer requestPreparer;
    private final PreparedChatExecutor chatExecutor;
    private final SessionExecutionRegistry sessionExecutionRegistry;
    private final ExecutionQueryService executionStates;
    private final SessionRepository sessionRepository;
    private final RootAdmission rootAdmission;
    private final ChatTurnService chatTurns;

    private final Set<Long> checking = ConcurrentHashMap.newKeySet();
    private final ScheduledExecutorService scanner = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("pending-task-scan").factory());
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();

    public void start() {
        scanner.scheduleWithFixedDelay(this::scan, 0, 500, TimeUnit.MILLISECONDS);
    }

    /**
     * 事件入口：把该会话最早一条可派发任务接上。
     */
    public void relay(long sessionId) {
        PendingTask task;
        RuntimeContext context;
        synchronized (ExecutionCoordination.monitor("control:" + sessionId)) {
            if (!rootAdmission.check(sessionId).allowed()) {
                return;
            }
            task = pendingTasks.claim(sessionId).orElse(null);
            if (task == null) {
                return;
            }
            try {
                requireQueueSession(sessionId);
                if (turnAlreadyAccepted(task)) {
                    pendingTasks.released(task.getId());
                    pendingTasks.discardTaskImages(sessionId, task);
                    log.info("待发送任务命中已受理轮次，丢弃: sessionId={}, taskId={}, commandId={}",
                            sessionId, task.getId(), taskCommandId(task));
                    return;
                }
                context = requestPreparer.prepare(toCommand(task));
                sessionExecutionRegistry.beginRoot(sessionId, context.executionContext().executionId());
            } catch (RuntimeException | LinkageError failure) {
                pendingTasks.released(task.getId());
                fail(sessionId, task.getId(), failure);
                return;
            }
        }

        RuntimeContext committed;
        try {
            committed = admission.admit(context, task.getId());
        } catch (RuntimeException | LinkageError failure) {
            pendingTasks.released(task.getId());
            fail(sessionId, task.getId(), failure);
            return;
        }

        pendingTasks.released(task.getId());
        chatExecutor.submitAsync(committed);
    }

    void scan() {
        try {
            List<Long> candidates = pendingTasks.dispatchableSessions().stream()
                    .filter(sessionId -> !checking.contains(sessionId)
                            && !ExecutionCoordination.isResumingSession(sessionId))
                    .toList();
            if (candidates.isEmpty()) {
                return;
            }
            Map<Long, List<ExecutionStatus>> states;
            try {
                states = executionStates.latestStatesBySession(candidates);
            } catch (RuntimeException failure) {
                log.warn("批量复查待发送任务失败: sessionCount={}", candidates.size(), failure);
                return;
            }
            for (Long sessionId : candidates) {
                if (states.getOrDefault(sessionId, List.of()).stream().anyMatch(state -> !state.isTerminal())) {
                    continue;
                }
                if (!checking.add(sessionId)) {
                    continue;
                }
                try {
                    workers.execute(() -> check(sessionId));
                } catch (RejectedExecutionException stopping) {
                    checking.remove(sessionId);
                    if (!workers.isShutdown()) {
                        log.warn("提交待发送复查失败: sessionId={}", sessionId, stopping);
                    }
                }
            }
        } catch (RuntimeException failure) {
            log.error("待发送任务兜底扫描失败", failure);
        }
    }

    private void check(long sessionId) {
        try {
            relay(sessionId);
        } catch (RuntimeException failure) {
            log.warn("复查待发送任务失败: sessionId={}", sessionId, failure);
        } finally {
            checking.remove(sessionId);
        }
    }

    @TransactionalEventListener(fallbackExecution = true)
    public void discardDeleted(SessionTreeDeleted event) {
        for (Long sessionId : event.sessionIds()) {
            synchronized (ExecutionCoordination.monitor("control:" + sessionId)) {
                pendingTasks.clear(sessionId);
            }
        }
    }

    @PreDestroy
    void close() {
        scanner.shutdownNow();
        workers.shutdownNow();
    }

    private ChatCommand toCommand(PendingTask task) {
        List<String> attachmentIds = task.getAttachments() == null ? List.of()
                : task.getAttachments().stream().map(MessageAttachment::id).toList();
        // 执行身份不随队列走：本轮用哪个 Agent 一律由会话行解析（见 RequestPreparer#resolveBinding）。
        Long executorAgentId = sessionRepository.findById(task.getSessionId())
                .map(Session::getExecutorAgentId).orElse(null);
        return new ChatCommand(task.getInput(),
                // 队列不存模型快照：本轮模型一律由派发时的服务端记录解析（见 RequestPreparer#effectiveCommand）。
                new ChatCommand.Target(task.getSessionId(), null, task.getWorkspaceId(),
                        null, executorAgentId),
                task.getMode(),
                ChatCommand.Attachments.of(List.of(), List.of(), attachmentIds),
                // 入队时已归档的 Schema 原样透传：图片引用带会话附件标识，派发直接复用。
                task.getInputSchemas(),
                taskCommandId(task));
    }

    private static String taskCommandId(PendingTask task) {
        String commandId = task.getCommandId();
        return commandId == null || commandId.isBlank() ? String.valueOf(task.getId()) : commandId;
    }

    private void requireQueueSession(long sessionId) {
        Session session = sessionRepository.findById(sessionId).orElseThrow(ClientException::new);
        if (session.isSubSession()) {
            throw new ClientException("请在根会话中管理待发送消息");
        }
    }

    private boolean turnAlreadyAccepted(PendingTask task) {
        return chatTurns.findByCommandId(taskCommandId(task)).isPresent();
    }

    private void fail(long sessionId, long taskId, Throwable failure) {
        String message = failure instanceof ClientException && failure.getMessage() != null
                ? failure.getMessage() : "待发送消息受理失败，请重试";
        pendingTasks.fail(sessionId, taskId, message);
        log.warn("待发送消息受理失败: sessionId={}, taskId={}", sessionId, taskId, failure);
    }
}
