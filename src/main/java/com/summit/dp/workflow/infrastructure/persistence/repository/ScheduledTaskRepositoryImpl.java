package com.summit.dp.workflow.infrastructure.persistence.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.ddd.infrastructure.repository.AbstractRepository;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import com.summit.dp.workflow.domain.scheduled.model.CronSchedule;
import com.summit.dp.workflow.domain.scheduled.model.FixedIntervalSchedule;
import com.summit.dp.workflow.domain.scheduled.model.ScheduleSpec;
import com.summit.dp.workflow.domain.scheduled.model.ScheduledTask;
import com.summit.dp.workflow.domain.scheduled.model.ScheduledTaskAttachment;
import com.summit.dp.workflow.domain.scheduled.model.ScheduledTaskRunStatus;
import com.summit.dp.workflow.domain.scheduled.model.ScheduledTaskScheduleType;
import com.summit.dp.workflow.domain.scheduled.model.ScheduledTaskStatus;
import com.summit.dp.workflow.domain.scheduled.repo.ScheduledTaskRepository;
import com.summit.dp.workflow.infrastructure.persistence.mapper.ScheduledTaskMapper;
import com.summit.dp.workflow.infrastructure.persistence.po.ScheduledTaskPO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

/**
 * 定时任务仓储实现：附件集合以 JSON CLOB 整存整取，调度抢占使用条件 UPDATE 防重入。
 */
@Repository
@RequiredArgsConstructor
public class ScheduledTaskRepositoryImpl extends AbstractRepository<ScheduledTask, ScheduledTaskPO, Long>
        implements ScheduledTaskRepository {

    private static final TypeReference<List<ScheduledTaskAttachment>> ATTACHMENTS = new TypeReference<>() {
    };

    private final ScheduledTaskMapper scheduledTaskMapper;
    private final ObjectMapper objectMapper;

    @Override
    protected BaseMapper<ScheduledTaskPO> mapper() {
        return scheduledTaskMapper;
    }

    @Override
    protected ScheduledTaskPO toPO(ScheduledTask entity) {
        ScheduleSpec schedule = entity.getSchedule();
        FixedIntervalSchedule interval = schedule instanceof FixedIntervalSchedule fixed ? fixed : null;
        CronSchedule cron = schedule instanceof CronSchedule calendar ? calendar : null;
        return ScheduledTaskPO.builder()
                .id(entity.getId())
                .title(entity.getTitle())
                .inputText(entity.getInputText())
                .attachments(writeAttachments(entity.getAttachments()))
                .modelId(entity.getModelId())
                .agentId(entity.getAgentId())
                .workspaceId(entity.getWorkspaceId())
                .permissionMode((entity.getPermissionMode() == null
                        ? AgentPermissionMode.READ_ONLY_REVIEW
                        : entity.getPermissionMode()).name())
                .scheduleType(schedule.type().name())
                .intervalMs(interval == null ? null : interval.intervalMs())
                .cronExpression(cron == null ? null : cron.expression())
                .timezone(cron == null ? null : cron.zone().getId())
                .retryIntervalPercent(entity.getRetryIntervalPercent())
                .targetSuccessCount(entity.getTargetSuccessCount())
                .successCount(entity.getSuccessCount())
                .maxConsecutiveRetries(entity.getMaxConsecutiveRetries())
                .consecutiveRetryCount(entity.getConsecutiveRetryCount())
                .status((entity.getStatus() == null ? ScheduledTaskStatus.ACTIVE : entity.getStatus()).name())
                .currentExecutionId(entity.getCurrentExecutionId())
                .currentSessionId(entity.getCurrentSessionId())
                .lastRunStatus(entity.getLastRunStatus() == null ? null : entity.getLastRunStatus().name())
                .lastSessionId(entity.getLastSessionId())
                .lastError(entity.getLastError())
                .nextRunAt(entity.getNextRunAt())
                .lastStartedAt(entity.getLastStartedAt())
                .lastFinishedAt(entity.getLastFinishedAt())
                .createdAt(entity.getCreatedAt())
                .updatedAt(entity.getUpdatedAt())
                .build();
    }

    @Override
    protected ScheduledTask toModel(ScheduledTaskPO po) {
        return ScheduledTask.builder()
                .id(po.getId())
                .title(po.getTitle())
                .inputText(po.getInputText())
                .attachments(readAttachments(po.getId(), po.getAttachments()))
                .modelId(po.getModelId())
                .agentId(po.getAgentId())
                .workspaceId(po.getWorkspaceId())
                .permissionMode(AgentPermissionMode.parseForScheduledTask(po.getPermissionMode()))
                .schedule(toSchedule(po))
                .retryIntervalPercent(po.getRetryIntervalPercent() == null ? 10 : po.getRetryIntervalPercent())
                .targetSuccessCount(po.getTargetSuccessCount())
                .successCount(po.getSuccessCount() == null ? 0 : po.getSuccessCount())
                .maxConsecutiveRetries(po.getMaxConsecutiveRetries() == null ? 0 : po.getMaxConsecutiveRetries())
                .consecutiveRetryCount(po.getConsecutiveRetryCount() == null ? 0 : po.getConsecutiveRetryCount())
                .status(ScheduledTaskStatus.fromName(po.getStatus()))
                .currentExecutionId(po.getCurrentExecutionId())
                .currentSessionId(po.getCurrentSessionId())
                .lastRunStatus(ScheduledTaskRunStatus.fromName(po.getLastRunStatus()))
                .lastSessionId(po.getLastSessionId())
                .lastError(po.getLastError())
                .nextRunAt(po.getNextRunAt())
                .lastStartedAt(po.getLastStartedAt())
                .lastFinishedAt(po.getLastFinishedAt())
                .createdAt(po.getCreatedAt())
                .updatedAt(po.getUpdatedAt())
                .build();
    }

    @Override
    public void save(ScheduledTask task) {
        scheduledTaskMapper.insert(toPO(task));
    }

    @Override
    public void update(ScheduledTask task) {
        scheduledTaskMapper.updateById(toPO(task));
    }

    @Override
    public void deleteById(long id) {
        scheduledTaskMapper.deleteById(id);
    }

    @Override
    public Optional<ScheduledTask> findById(long id) {
        return Optional.ofNullable(scheduledTaskMapper.selectById(id)).map(this::toModel);
    }

    @Override
    public List<ScheduledTask> findAll() {
        return scheduledTaskMapper.selectList(new LambdaQueryWrapper<ScheduledTaskPO>()
                        .orderByDesc(ScheduledTaskPO::getId))
                .stream().map(this::toModel).toList();
    }

    @Override
    public List<ScheduledTask> findDue(Instant now, int limit) {
        int safeLimit = Math.max(1, limit);
        return scheduledTaskMapper.selectList(new LambdaQueryWrapper<ScheduledTaskPO>()
                        .eq(ScheduledTaskPO::getStatus, ScheduledTaskStatus.ACTIVE.name())
                        .le(ScheduledTaskPO::getNextRunAt, now)
                        .orderByAsc(ScheduledTaskPO::getNextRunAt)
                        .last("LIMIT " + safeLimit))
                .stream().map(this::toModel).toList();
    }

    @Override
    public List<ScheduledTask> findInFlight() {
        return scheduledTaskMapper.selectList(new LambdaQueryWrapper<ScheduledTaskPO>()
                        .isNotNull(ScheduledTaskPO::getCurrentExecutionId)
                        .orderByAsc(ScheduledTaskPO::getId))
                .stream().map(this::toModel).toList();
    }

    @Override
    public Optional<ScheduledTask> findByCurrentExecutionId(long executionId) {
        return Optional.ofNullable(scheduledTaskMapper.selectOne(new LambdaQueryWrapper<ScheduledTaskPO>()
                        .eq(ScheduledTaskPO::getCurrentExecutionId, executionId)))
                .map(this::toModel);
    }

    @Override
    public boolean claimForRun(long id, long executionId, Instant now) {
        return scheduledTaskMapper.update(null, new LambdaUpdateWrapper<ScheduledTaskPO>()
                .eq(ScheduledTaskPO::getId, id)
                .eq(ScheduledTaskPO::getStatus, ScheduledTaskStatus.ACTIVE.name())
                .le(ScheduledTaskPO::getNextRunAt, now)
                .isNull(ScheduledTaskPO::getCurrentExecutionId)
                .set(ScheduledTaskPO::getCurrentExecutionId, executionId)
                .set(ScheduledTaskPO::getLastStartedAt, now)
                .set(ScheduledTaskPO::getUpdatedAt, now)) == 1;
    }

    @Override
    public boolean bindClaimedSession(long id, long executionId, long sessionId) {
        return scheduledTaskMapper.update(null, new LambdaUpdateWrapper<ScheduledTaskPO>()
                .eq(ScheduledTaskPO::getId, id)
                .eq(ScheduledTaskPO::getCurrentExecutionId, executionId)
                .set(ScheduledTaskPO::getCurrentSessionId, sessionId)) == 1;
    }

    @Override
    public boolean applySettlement(long id, Long expectedExecutionId, ScheduledTaskStatus expectedStatus,
                                   ScheduledTask settled) {
        LambdaUpdateWrapper<ScheduledTaskPO> update = new LambdaUpdateWrapper<ScheduledTaskPO>()
                .eq(ScheduledTaskPO::getId, id)
                .eq(ScheduledTaskPO::getStatus, expectedStatus.name())
                .set(ScheduledTaskPO::getStatus, settled.getStatus().name())
                .set(ScheduledTaskPO::getSuccessCount, settled.getSuccessCount())
                .set(ScheduledTaskPO::getConsecutiveRetryCount, settled.getConsecutiveRetryCount())
                .set(ScheduledTaskPO::getCurrentExecutionId, settled.getCurrentExecutionId())
                .set(ScheduledTaskPO::getCurrentSessionId, settled.getCurrentSessionId())
                .set(ScheduledTaskPO::getLastRunStatus,
                        settled.getLastRunStatus() == null ? null : settled.getLastRunStatus().name())
                .set(ScheduledTaskPO::getLastSessionId, settled.getLastSessionId())
                .set(ScheduledTaskPO::getLastError, settled.getLastError())
                .set(ScheduledTaskPO::getNextRunAt, settled.getNextRunAt())
                .set(ScheduledTaskPO::getLastFinishedAt, settled.getLastFinishedAt())
                .set(ScheduledTaskPO::getUpdatedAt, settled.getUpdatedAt());
        if (expectedExecutionId == null) {
            update.isNull(ScheduledTaskPO::getCurrentExecutionId);
        } else {
            update.eq(ScheduledTaskPO::getCurrentExecutionId, expectedExecutionId);
        }
        return scheduledTaskMapper.update(null, update) == 1;
    }

    /**
     * 按判别码还原调度规范。
     *
     * <p>历史行没有 {@code schedule_type} 列（V40 之前），判别码缺省即 {@code FIXED_INTERVAL}，
     * 与这些行的实际语义一致；因此老任务无需数据迁移。</p>
     */
    private ScheduleSpec toSchedule(ScheduledTaskPO po) {
        ScheduledTaskScheduleType type = ScheduledTaskScheduleType.fromName(po.getScheduleType());
        if (type == ScheduledTaskScheduleType.CRON) {
            ZoneId zone = po.getTimezone() == null || po.getTimezone().isBlank()
                    ? ZoneId.systemDefault()
                    : ZoneId.of(po.getTimezone());
            return new CronSchedule(po.getCronExpression(), zone);
        }
        long intervalMs = po.getIntervalMs() == null ? ScheduledTask.MIN_INTERVAL_MS : po.getIntervalMs();
        return new FixedIntervalSchedule(intervalMs);
    }

    private String writeAttachments(List<ScheduledTaskAttachment> attachments) {
        try {
            return objectMapper.writeValueAsString(attachments == null ? List.of() : attachments);
        } catch (JsonProcessingException failure) {
            throw new ClientException("定时任务附件信息保存失败: " + failure.getOriginalMessage());
        }
    }

    private List<ScheduledTaskAttachment> readAttachments(Long taskId, String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, ATTACHMENTS);
        } catch (JsonProcessingException failure) {
            throw new ClientException("定时任务附件信息读取失败: taskId=" + taskId);
        }
    }
}
