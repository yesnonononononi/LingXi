package com.summit.dp.workflow.application.scheduled;

import cn.hutool.core.util.IdUtil;
import com.summit.dp.agent.application.service.AgentService;
import com.summit.dp.model.application.service.ModelService;
import com.summit.dp.session.application.service.SessionService;
import com.summit.dp.session.domain.model.SessionMessage;
import com.summit.dp.shared.event.ScheduledTaskChangedEvent;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.vo.SessionVO;
import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import com.summit.dp.workflow.application.chat.ChatInputRules;
import com.summit.dp.workflow.domain.scheduled.model.CronSchedule;
import com.summit.dp.workflow.domain.scheduled.model.FixedIntervalSchedule;
import com.summit.dp.workflow.domain.scheduled.model.ScheduleSpec;
import com.summit.dp.workflow.domain.scheduled.model.ScheduledTask;
import com.summit.dp.workflow.domain.scheduled.model.ScheduledTaskAttachment;
import com.summit.dp.workflow.domain.scheduled.model.ScheduledTaskScheduleType;
import com.summit.dp.workflow.domain.scheduled.model.ScheduledTaskStatus;
import com.summit.dp.workflow.domain.scheduled.repo.ScheduledTaskRepository;
import com.summit.dp.workspace.application.service.WorkspaceService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * 定时任务管理应用服务：CRUD、启停、图片附件持久化及关联审计会话查询。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ScheduledTaskService {

    /** 未指定间隔时的缺省值：10 分钟。 */
    private static final long DEFAULT_INTERVAL_MS = 600_000L;

    private final ScheduledTaskRepository repository;
    private final ScheduledTaskAttachmentStore attachmentStore;
    private final SessionService sessionService;
    private final WorkspaceService workspaceService;
    private final ModelService modelService;
    private final AgentService agentService;
    private final ChatInputRules chatInputRules;
    private final ApplicationEventPublisher events;

    public List<ScheduledTaskVO> list() {
        return repository.findAll().stream().map(ScheduledTaskVO::from).toList();
    }

    public ScheduledTaskVO findById(long id) {
        return ScheduledTaskVO.from(requireTask(id));
    }

    @Transactional(rollbackFor = Exception.class)
    public ScheduledTaskVO create(ScheduledTaskCommand command) {
        ValidatedInput input = validate(command);
        Instant now = Instant.now();
        boolean runImmediately = Boolean.TRUE.equals(command.runImmediately());
        Instant nextRunAt = runImmediately ? now : input.schedule().nextAfter(now);
        ScheduledTask task = ScheduledTask.builder()
                .id(IdUtil.getSnowflakeNextId())
                .title(input.title())
                .inputText(input.inputText())
                .attachments(List.of())
                .modelId(input.modelId())
                .agentId(input.agentId())
                .workspaceId(input.workspaceId())
                .permissionMode(input.permissionMode())
                .schedule(input.schedule())
                .retryIntervalPercent(input.retryIntervalPercent())
                .targetSuccessCount(input.targetSuccessCount())
                .successCount(0)
                .maxConsecutiveRetries(input.maxConsecutiveRetries())
                .consecutiveRetryCount(0)
                // 表达式已无后续触发点时直接收为 COMPLETED，不留永不触发的 ACTIVE 任务。
                .status(nextRunAt == null ? ScheduledTaskStatus.COMPLETED : ScheduledTaskStatus.ACTIVE)
                .nextRunAt(nextRunAt)
                .createdAt(now)
                .updatedAt(now)
                .build();
        repository.save(task);
        publishChanged(ScheduledTaskChangedEvent.CREATED, task);
        return ScheduledTaskVO.from(task);
    }

    @Transactional(rollbackFor = Exception.class)
    public ScheduledTaskVO update(long id, ScheduledTaskCommand command) {
        ScheduledTask existing = requireTask(id);
        if (existing.isRunning()) {
            throw new ClientException("任务正在执行中，请等待本轮结束或暂停后再修改");
        }
        ValidatedInput input = validate(command);
        Instant now = Instant.now();
        boolean runImmediately = Boolean.TRUE.equals(command.runImmediately());
        boolean scheduleChanged = !existing.getSchedule().equals(input.schedule());
        ScheduledTask updated = existing.toBuilder()
                .title(input.title())
                .inputText(input.inputText())
                .modelId(input.modelId())
                .agentId(input.agentId())
                .workspaceId(input.workspaceId())
                .permissionMode(input.permissionMode())
                .schedule(input.schedule())
                .retryIntervalPercent(input.retryIntervalPercent())
                .targetSuccessCount(input.targetSuccessCount())
                .maxConsecutiveRetries(input.maxConsecutiveRetries())
                .updatedAt(now)
                .build();
        if (updated.getTargetSuccessCount() != null && updated.getSuccessCount() >= updated.getTargetSuccessCount()) {
            updated = updated.toBuilder().status(ScheduledTaskStatus.COMPLETED).nextRunAt(null).build();
        } else if (updated.getStatus() == ScheduledTaskStatus.COMPLETED) {
            updated.resume(now, runImmediately);
        } else if (updated.getStatus() == ScheduledTaskStatus.ACTIVE && (scheduleChanged || runImmediately)) {
            Instant base = updated.getLastFinishedAt() != null ? updated.getLastFinishedAt() : now;
            updated = reschedule(updated, base, runImmediately);
        }
        repository.update(updated);
        publishChanged(ScheduledTaskChangedEvent.UPDATED, updated);
        return ScheduledTaskVO.from(updated);
    }

    /**
     * 按新的调度规范重排下次触发时间。
     *
     * <p>cron 表达式可能已无后续格点：此时直接收为 COMPLETED，与聚合根结算时的口径保持一致，
     * 不让「等待中但永不触发」的状态从更新入口溜进库。</p>
     */
    private static ScheduledTask reschedule(ScheduledTask task, Instant base, boolean runImmediately) {
        if (runImmediately) {
            return task.toBuilder().nextRunAt(base).build();
        }
        Instant next = task.getSchedule().nextAfter(base);
        return next == null
                ? task.toBuilder().status(ScheduledTaskStatus.COMPLETED).nextRunAt(null).build()
                : task.toBuilder().nextRunAt(next).build();
    }

    @Transactional(rollbackFor = Exception.class)
    public ScheduledTaskVO pause(long id) {
        ScheduledTask task = requireTask(id);
        task.pause(Instant.now());
        repository.update(task);
        publishChanged(ScheduledTaskChangedEvent.PAUSED, task);
        return ScheduledTaskVO.from(task);
    }

    @Transactional(rollbackFor = Exception.class)
    public ScheduledTaskVO resume(long id, boolean runImmediately) {
        ScheduledTask task = requireTask(id);
        if (task.isRunning()) {
            return ScheduledTaskVO.from(task);
        }
        task.resume(Instant.now(), runImmediately);
        repository.update(task);
        publishChanged(ScheduledTaskChangedEvent.RESUMED, task);
        return ScheduledTaskVO.from(task);
    }

    /**
     * 删除定时任务定义、持久化附件，以及它派生出的全部审计会话。
     *
     * <p><b>会话必须跟着走</b>：审计会话只挂在这个任务上 —— 普通侧栏按 {@code source} 过滤掉
     * {@code SCHEDULED}，任务行一消失，这些会话就再没有入口能打开，只剩一堆指向已删任务的孤儿行
     * 占着库和磁盘。</p>
     *
     * <p><b>先删会话再删任务行</b>：会话删除链路上的执行闸门可能拒绝（树里还有线程在跑），
     * 拒绝时任务行还在，用户看到报错后任务依然完整可重试；反过来先删任务行，失败就只剩半截状态。</p>
     */
    @Transactional(rollbackFor = Exception.class)
    public void delete(long id) {
        ScheduledTask task = requireTask(id);
        if (task.isRunning()) {
            throw new ClientException("任务正在执行中，请先停止当前运行后再删除");
        }
        sessionService.deleteByScheduledTask(id);
        repository.deleteById(id);
        attachmentStore.deleteTask(id);
        publishChanged(ScheduledTaskChangedEvent.DELETED, task);
        log.info("删除定时任务及其审计会话: taskId={}", id);
    }

    public List<SessionVO> listSessions(long taskId) {
        requireTask(taskId);
        return sessionService.listByScheduledTask(taskId).getData();
    }

    @Transactional(rollbackFor = Exception.class)
    public ScheduledTaskVO uploadAttachment(long taskId, MultipartFile file) {
        ScheduledTask task = requireTask(taskId);
        if (file == null || file.isEmpty()) {
            throw new ClientException("上传图片不能为空");
        }
        List<ScheduledTaskAttachment> current = new ArrayList<>(task.getAttachments());
        if (current.size() >= SessionMessage.MAX_IMAGE_COUNT) {
            throw new ClientException("每个定时任务最多绑定 " + SessionMessage.MAX_IMAGE_COUNT + " 张图片");
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException failure) {
            throw new ClientException("读取上传图片失败: " + failure.getMessage());
        }
        ScheduledTaskAttachment stored = attachmentStore.store(taskId, file.getOriginalFilename(), file.getContentType(), bytes);
        if (current.stream().noneMatch(item -> Objects.equals(item.id(), stored.id()))) {
            current.add(stored);
            ScheduledTask updated = task.toBuilder().attachments(List.copyOf(current)).updatedAt(Instant.now()).build();
            repository.update(updated);
            return ScheduledTaskVO.from(updated);
        }
        return ScheduledTaskVO.from(task);
    }

    public AttachmentBytes readAttachment(long taskId, String attachmentId) {
        ScheduledTask task = requireTask(taskId);
        ScheduledTaskAttachment match = task.getAttachments().stream()
                .filter(item -> Objects.equals(item.id(), attachmentId))
                .findFirst()
                .orElseThrow(() -> new ClientException("定时任务图片不存在"));
        return new AttachmentBytes(match.mime(), attachmentStore.read(match));
    }

    @Transactional(rollbackFor = Exception.class)
    public ScheduledTaskVO deleteAttachment(long taskId, String attachmentId) {
        ScheduledTask task = requireTask(taskId);
        List<ScheduledTaskAttachment> remaining = task.getAttachments().stream()
                .filter(item -> !Objects.equals(item.id(), attachmentId))
                .toList();
        ScheduledTask updated = task.toBuilder().attachments(remaining).updatedAt(Instant.now()).build();
        repository.update(updated);
        attachmentStore.deleteAttachment(taskId, attachmentId);
        return ScheduledTaskVO.from(updated);
    }

    private ScheduledTask requireTask(long id) {
        return repository.findById(id).orElseThrow(() -> new ClientException("定时任务不存在: " + id));
    }

    /**
     * 推送任务定义变更：由 {@code ApplicationEventStream} 在事务提交后转成 SSE，
     * 让已经打开的任务面板自己刷新，不用等用户关掉再开。
     */
    private void publishChanged(String action, ScheduledTask task) {
        events.publishEvent(new ScheduledTaskChangedEvent(task.getId(), action, task.getTitle()));
    }

    private ValidatedInput validate(ScheduledTaskCommand command) {
        if (command == null || command.inputText() == null || command.inputText().isBlank()) {
            throw new ClientException("定时任务指令内容不能为空");
        }
        String inputText = command.inputText().strip();
        chatInputRules.check(inputText);

        String title = command.title() == null || command.title().isBlank() ? null : command.title().strip();
        if (title != null && title.length() > 128) {
            title = title.substring(0, 128);
        }
        ScheduleSpec schedule = resolveSchedule(command);
        int retryPercent = command.retryIntervalPercent() == null ? 10 : command.retryIntervalPercent();
        if (retryPercent < 1 || retryPercent > 100) {
            throw new ClientException("重试间隔百分比必须在 1 到 100 之间");
        }
        Integer targetSuccess = command.targetSuccessCount();
        if (targetSuccess != null && targetSuccess < 1) {
            throw new ClientException("目标成功次数必须大于等于 1，不限制请留空");
        }
        int maxRetries = command.maxConsecutiveRetries() == null ? 0 : command.maxConsecutiveRetries();
        if (maxRetries < 0) {
            throw new ClientException("最大连续重试次数不能为负数");
        }
        AgentPermissionMode permissionMode;
        try {
            permissionMode = AgentPermissionMode.parseForScheduledTask(command.permissionMode());
        } catch (IllegalArgumentException invalid) {
            throw new ClientException(invalid.getMessage());
        }
        if (command.workspaceId() != null) {
            workspaceService.findById(command.workspaceId());
        }
        if (command.modelId() != null && modelService.findById(command.modelId()).getData() == null) {
            throw new ClientException("指定的模型不存在: " + command.modelId());
        }
        if (command.agentId() != null && agentService.findById(command.agentId()).getData() == null) {
            throw new ClientException("指定的 Agent 不存在: " + command.agentId());
        }
        return new ValidatedInput(title, inputText, command.modelId(), command.agentId(), command.workspaceId(),
                permissionMode, schedule, retryPercent, targetSuccess, maxRetries);
    }

    /**
     * 解析调度规范：判别码决定看哪一组参数，非法值直接给用户可执行的提示。
     *
     * <p>判别码缺省时按「给了 cron 表达式就是 cron」推断，兼容还没带 {@code scheduleType} 的老客户端；
     * 一旦显式给了判别码就只认它，不替用户猜。</p>
     */
    private ScheduleSpec resolveSchedule(ScheduledTaskCommand command) {
        try {
            if (resolveScheduleType(command) == ScheduledTaskScheduleType.CRON) {
                return new CronSchedule(command.cronExpression(), resolveZone(command.timezone()));
            }
            long intervalMs = command.intervalMs() == null ? DEFAULT_INTERVAL_MS : command.intervalMs();
            return new FixedIntervalSchedule(intervalMs);
        } catch (IllegalArgumentException invalid) {
            throw new ClientException(invalid.getMessage());
        }
    }

    private static ScheduledTaskScheduleType resolveScheduleType(ScheduledTaskCommand command) {
        if (command.scheduleType() != null && !command.scheduleType().isBlank()) {
            try {
                return ScheduledTaskScheduleType.valueOf(command.scheduleType().strip().toUpperCase());
            } catch (IllegalArgumentException unknown) {
                throw new IllegalArgumentException("不支持的调度类型: " + command.scheduleType()
                        + "，可选 " + Arrays.toString(ScheduledTaskScheduleType.values()));
            }
        }
        return command.cronExpression() == null || command.cronExpression().isBlank()
                ? ScheduledTaskScheduleType.FIXED_INTERVAL
                : ScheduledTaskScheduleType.CRON;
    }

    /** 时区留空取运行环境时区：桌面应用单机，用户没表态时按他当前所在的时钟走。 */
    private static ZoneId resolveZone(String raw) {
        if (raw == null || raw.isBlank()) {
            return ZoneId.systemDefault();
        }
        try {
            return ZoneId.of(raw.strip());
        } catch (DateTimeException invalid) {
            throw new IllegalArgumentException("时区非法: " + raw);
        }
    }

    public record AttachmentBytes(String mime, byte[] data) {
    }

    private record ValidatedInput(String title, String inputText, Long modelId, Long agentId, Long workspaceId,
                                  AgentPermissionMode permissionMode, ScheduleSpec schedule,
                                  int retryIntervalPercent,
                                  Integer targetSuccessCount, int maxConsecutiveRetries) {
    }
}
