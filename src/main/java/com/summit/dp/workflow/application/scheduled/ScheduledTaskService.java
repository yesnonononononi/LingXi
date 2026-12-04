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

    /** 调度判别码：补丁合并时据此判断要沿用哪一组调度参数。 */
    private static final String FIXED_INTERVAL = ScheduledTaskScheduleType.FIXED_INTERVAL.name();
    private static final String CRON = ScheduledTaskScheduleType.CRON.name();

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
     * 补丁式修改：只覆盖给定字段，未给的字段一律沿用现值。
     *
     * <p>与 {@link #update(long, ScheduledTaskCommand)} 的区别只在「空值含义」这一层 —— 补丁先合并成
     * 一份完整的命令，再走同一条校验与重排链路，因此不存在第二份业务规则。</p>
     *
     * <p>身份与权限不在补丁里：它们由创建时固化，改任务不该改「谁在跑、能改什么」。</p>
     */
    @Transactional(rollbackFor = Exception.class)
    public ScheduledTaskVO patch(long id, ScheduledTaskPatch patch) {
        ScheduledTask existing = requireTask(id);
        return update(id, merge(existing, patch));
    }

    /** 现值 + 补丁 → 完整命令：合并口径写在这里，避免校验与重排各猜一次。 */
    private static ScheduledTaskCommand merge(ScheduledTask existing, ScheduledTaskPatch patch) {
        Scheduling merged = mergeSchedule(existing, patch);
        return new ScheduledTaskCommand(
                patch.title() == null ? existing.getTitle() : patch.title(),
                patch.inputText() == null ? existing.getInputText() : patch.inputText(),
                existing.getModelId(),
                existing.getAgentId(),
                existing.getWorkspaceId(),
                existing.getPermissionMode() == null ? null : existing.getPermissionMode().name(),
                merged.scheduleType(),
                merged.intervalMs(),
                merged.cronExpression(),
                merged.timezone(),
                patch.retryIntervalPercent() == null ? existing.getRetryIntervalPercent() : patch.retryIntervalPercent(),
                patch.targetSuccessCount() == null ? existing.getTargetSuccessCount() : patch.targetSuccessCount(),
                patch.maxConsecutiveRetries() == null
                        ? existing.getMaxConsecutiveRetries() : patch.maxConsecutiveRetries(),
                patch.runImmediately());
    }

    /**
     * 调度参数合并：判别码决定看哪一组，没给新参数就沿用原调度。
     *
     * <p>切到另一种调度必须带上对应参数 —— 固定间隔任务没有 cron 表达式可继承，反过来也一样。
     * 此时直接给可执行的提示，而不是猜一个默认值把任务跑到用户没要求的节奏上。</p>
     */
    private static Scheduling mergeSchedule(ScheduledTask existing, ScheduledTaskPatch patch) {
        ScheduleSpec current = existing.getSchedule();
        String scheduleType = patch.scheduleType();
        boolean cronRequested = (scheduleType != null && CRON.equalsIgnoreCase(scheduleType.trim()))
                || hasText(patch.cronExpression());
        boolean intervalRequested = patch.intervalMs() != null
                || (scheduleType != null && FIXED_INTERVAL.equalsIgnoreCase(scheduleType.trim()));

        if (cronRequested) {
            String expression = hasText(patch.cronExpression())
                    ? patch.cronExpression()
                    : current instanceof CronSchedule cron ? cron.expression() : null;
            if (!hasText(expression)) {
                throw new ClientException("改为 cron 调度必须提供 cronExpression（5 段：分 时 日 月 周）");
            }
            String zone = hasText(patch.timezone())
                    ? patch.timezone()
                    : current instanceof CronSchedule cron ? cron.zone().getId() : null;
            return new Scheduling(CRON, null, expression, zone);
        }
        if (intervalRequested) {
            Long intervalMs = patch.intervalMs() != null
                    ? patch.intervalMs()
                    : current instanceof FixedIntervalSchedule fixed ? fixed.intervalMs() : null;
            if (intervalMs == null) {
                throw new ClientException("改为固定间隔调度必须提供 interval（value + unit）");
            }
            return new Scheduling(FIXED_INTERVAL, intervalMs, null, null);
        }
        return current instanceof CronSchedule cron
                ? new Scheduling(CRON, null, cron.expression(), cron.zone().getId())
                : new Scheduling(FIXED_INTERVAL, ((FixedIntervalSchedule) current).intervalMs(), null, null);
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    /** 合并后的调度三件套：判别码与非空的那一组参数。 */
    private record Scheduling(String scheduleType, Long intervalMs, String cronExpression, String timezone) {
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
            // 非正数即「不限次数」：编辑器清空表单回传的就是 0，界面与 Agent 两条入口必须给同一答案。
            // 旧行为是抛错，等于「一旦设过次数就再也改不回不限」，把功能锁死在一个不可恢复的分支里。
            targetSuccess = null;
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
