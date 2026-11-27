package com.summit.dp.workflow.application.scheduled;

import cn.hutool.core.util.IdUtil;
import com.summit.dp.agent.application.service.AgentService;
import com.summit.dp.model.application.service.ModelService;
import com.summit.dp.session.application.service.SessionService;
import com.summit.dp.session.domain.model.SessionMessage;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.vo.SessionVO;
import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import com.summit.dp.workflow.application.chat.ChatInputRules;
import com.summit.dp.workflow.domain.scheduled.model.ScheduledTask;
import com.summit.dp.workflow.domain.scheduled.model.ScheduledTaskAttachment;
import com.summit.dp.workflow.domain.scheduled.model.ScheduledTaskStatus;
import com.summit.dp.workflow.domain.scheduled.repo.ScheduledTaskRepository;
import com.summit.dp.workspace.application.service.WorkspaceService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 定时任务管理应用服务：CRUD、启停、图片附件持久化及关联审计会话查询。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ScheduledTaskService {

    private final ScheduledTaskRepository repository;
    private final ScheduledTaskAttachmentStore attachmentStore;
    private final SessionService sessionService;
    private final WorkspaceService workspaceService;
    private final ModelService modelService;
    private final AgentService agentService;
    private final ChatInputRules chatInputRules;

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
        ScheduledTask task = ScheduledTask.builder()
                .id(IdUtil.getSnowflakeNextId())
                .title(input.title())
                .inputText(input.inputText())
                .attachments(List.of())
                .modelId(input.modelId())
                .agentId(input.agentId())
                .workspaceId(input.workspaceId())
                .permissionMode(input.permissionMode())
                .intervalMs(input.intervalMs())
                .retryIntervalPercent(input.retryIntervalPercent())
                .targetSuccessCount(input.targetSuccessCount())
                .successCount(0)
                .maxConsecutiveRetries(input.maxConsecutiveRetries())
                .consecutiveRetryCount(0)
                .status(ScheduledTaskStatus.ACTIVE)
                .nextRunAt(runImmediately ? now : now.plusMillis(input.intervalMs()))
                .createdAt(now)
                .updatedAt(now)
                .build();
        repository.save(task);
        return ScheduledTaskVO.from(task);
    }

    @Transactional(rollbackFor = Exception.class)
    public ScheduledTaskVO update(long id, ScheduledTaskCommand command) {
        ScheduledTask existing = requireTask(id);
        if (existing.getStatus() == ScheduledTaskStatus.RUNNING) {
            throw new ClientException("任务正在执行中，请等待本轮结束或暂停后再修改");
        }
        ValidatedInput input = validate(command);
        Instant now = Instant.now();
        boolean intervalChanged = existing.getIntervalMs() != input.intervalMs();
        ScheduledTask updated = existing.toBuilder()
                .title(input.title())
                .inputText(input.inputText())
                .modelId(input.modelId())
                .agentId(input.agentId())
                .workspaceId(input.workspaceId())
                .permissionMode(input.permissionMode())
                .intervalMs(input.intervalMs())
                .retryIntervalPercent(input.retryIntervalPercent())
                .targetSuccessCount(input.targetSuccessCount())
                .maxConsecutiveRetries(input.maxConsecutiveRetries())
                .updatedAt(now)
                .build();
        if (updated.getTargetSuccessCount() != null && updated.getSuccessCount() >= updated.getTargetSuccessCount()) {
            updated = updated.toBuilder().status(ScheduledTaskStatus.COMPLETED).nextRunAt(null).build();
        } else if (updated.getStatus() == ScheduledTaskStatus.COMPLETED) {
            updated.resume(now, Boolean.TRUE.equals(command.runImmediately()));
        } else if (updated.getStatus() == ScheduledTaskStatus.ACTIVE && (intervalChanged || Boolean.TRUE.equals(command.runImmediately()))) {
            Instant base = updated.getLastFinishedAt() != null ? updated.getLastFinishedAt() : now;
            Instant next = Boolean.TRUE.equals(command.runImmediately()) ? now : base.plusMillis(input.intervalMs());
            updated = updated.toBuilder().nextRunAt(next).build();
        }
        repository.update(updated);
        return ScheduledTaskVO.from(updated);
    }

    @Transactional(rollbackFor = Exception.class)
    public ScheduledTaskVO pause(long id) {
        ScheduledTask task = requireTask(id);
        task.pause(Instant.now());
        repository.update(task);
        return ScheduledTaskVO.from(task);
    }

    @Transactional(rollbackFor = Exception.class)
    public ScheduledTaskVO resume(long id, boolean runImmediately) {
        ScheduledTask task = requireTask(id);
        if (task.getStatus() == ScheduledTaskStatus.RUNNING) {
            return ScheduledTaskVO.from(task);
        }
        task.resume(Instant.now(), runImmediately);
        repository.update(task);
        return ScheduledTaskVO.from(task);
    }

    /**
     * 删除定时任务定义与持久化附件；关联的历史审计会话（{@code session.source = SCHEDULED}）
     * 不做级联删除，生命周期由用户自行审计与删除。
     */
    @Transactional(rollbackFor = Exception.class)
    public void delete(long id) {
        ScheduledTask task = requireTask(id);
        if (task.getStatus() == ScheduledTaskStatus.RUNNING) {
            throw new ClientException("任务正在执行中，请先停止当前运行后再删除");
        }
        repository.deleteById(id);
        attachmentStore.deleteTask(id);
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
        long intervalMs = command.intervalMs() == null ? 600_000L : command.intervalMs();
        if (intervalMs < ScheduledTask.MIN_INTERVAL_MS) {
            throw new ClientException("定时间隔不能小于 " + (ScheduledTask.MIN_INTERVAL_MS / 1000) + " 秒");
        }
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
                permissionMode, intervalMs, retryPercent, targetSuccess, maxRetries);
    }

    public record AttachmentBytes(String mime, byte[] data) {
    }

    private record ValidatedInput(String title, String inputText, Long modelId, Long agentId, Long workspaceId,
                                 AgentPermissionMode permissionMode, long intervalMs, int retryIntervalPercent,
                                 Integer targetSuccessCount, int maxConsecutiveRetries) {
    }
}
