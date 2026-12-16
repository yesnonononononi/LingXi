package com.summit.dp.agentflow.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.summit.ddd.infrastructure.repository.AbstractRepository;
import com.summit.dp.agentflow.domain.model.WorkflowRun;
import com.summit.dp.agentflow.domain.model.WorkflowRunStatus;
import com.summit.dp.agentflow.domain.repository.WorkflowRunRepository;
import com.summit.dp.agentflow.infrastructure.persistence.mapper.WorkflowRunMapper;
import com.summit.dp.agentflow.infrastructure.persistence.po.WorkflowRunPO;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/** 工作流运行实例仓储：H2 行表，按会话与按模板各一条查询入口。 */
@Repository
public class WorkflowRunRepositoryImpl extends AbstractRepository<WorkflowRun, WorkflowRunPO, Long>
        implements WorkflowRunRepository {

    private final WorkflowRunMapper mapper;

    public WorkflowRunRepositoryImpl(WorkflowRunMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    protected BaseMapper<WorkflowRunPO> mapper() {
        return mapper;
    }

    @Override
    public List<WorkflowRun> findBySessionId(long sessionId) {
        return findListBy(new LambdaQueryWrapper<WorkflowRunPO>()
                .eq(WorkflowRunPO::getSessionId, sessionId)
                .orderByDesc(WorkflowRunPO::getCreateAt)
                .orderByDesc(WorkflowRunPO::getId));
    }

    @Override
    public List<WorkflowRun> findByWorkflowId(long workflowId) {
        return findListBy(new LambdaQueryWrapper<WorkflowRunPO>()
                .eq(WorkflowRunPO::getWorkflowId, workflowId)
                .orderByDesc(WorkflowRunPO::getCreateAt)
                .orderByDesc(WorkflowRunPO::getId));
    }

    @Override
    public Set<Long> findSessionIdsWithRuns(Collection<Long> sessionIds) {
        if (sessionIds == null || sessionIds.isEmpty()) {
            return Set.of();
        }
        return mapper.selectList(new LambdaQueryWrapper<WorkflowRunPO>()
                        .select(WorkflowRunPO::getSessionId)
                        .in(WorkflowRunPO::getSessionId, sessionIds))
                .stream()
                .map(WorkflowRunPO::getSessionId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
    }

    @Override
    public void deleteById(long id) {
        mapper.deleteById(id);
    }

    @Override
    public void deleteBySessionIds(Collection<Long> sessionIds) {
        if (sessionIds == null || sessionIds.isEmpty()) {
            return;
        }
        mapper.delete(new LambdaQueryWrapper<WorkflowRunPO>().in(WorkflowRunPO::getSessionId, sessionIds));
    }

    @Override
    public List<Long> findUnfinishedIds() {
        return mapper.selectList(new LambdaQueryWrapper<WorkflowRunPO>()
                        .select(WorkflowRunPO::getId)
                        .in(WorkflowRunPO::getStatus, WorkflowRunStatus.PREPARED.name(),
                                WorkflowRunStatus.RUNNING.name(), WorkflowRunStatus.SUSPENDED.name()))
                .stream()
                .map(WorkflowRunPO::getId)
                .toList();
    }

    @Override
    public int interruptUnfinished(Instant now) {
        return mapper.update(null, new LambdaUpdateWrapper<WorkflowRunPO>()
                .in(WorkflowRunPO::getStatus, WorkflowRunStatus.PREPARED.name(),
                        WorkflowRunStatus.RUNNING.name(), WorkflowRunStatus.SUSPENDED.name())
                .set(WorkflowRunPO::getStatus, WorkflowRunStatus.INTERRUPTED.name())
                .set(WorkflowRunPO::getEndAt, now)
                .set(WorkflowRunPO::getUpdateAt, now)
                .setSql("version = version + 1"));
    }

    @Override
    protected WorkflowRun toModel(WorkflowRunPO po) {
        return WorkflowRun.builder()
                .id(po.getId())
                .workflowId(po.getWorkflowId())
                .workflowTitle(po.getWorkflowTitle())
                .workflowVersion(po.getWorkflowVersion() == null ? 1 : po.getWorkflowVersion())
                .sessionId(po.getSessionId())
                .turnId(po.getTurnId())
                .entryNodeId(po.getEntryNodeId())
                .currentNodeId(po.getCurrentNodeId())
                .status(WorkflowRunStatus.parse(po.getStatus()))
                .inputTokens(po.getInputTokens() == null ? 0 : po.getInputTokens())
                .outputTokens(po.getOutputTokens() == null ? 0 : po.getOutputTokens())
                .durationMs(po.getDurationMs())
                .version(po.getVersion() == null ? 1 : po.getVersion())
                .startAt(po.getStartAt())
                .endAt(po.getEndAt())
                .createAt(po.getCreateAt())
                .updateAt(po.getUpdateAt())
                .build();
    }

    @Override
    protected WorkflowRunPO toPO(WorkflowRun model) {
        return WorkflowRunPO.builder()
                .id(model.getId())
                .workflowId(model.getWorkflowId())
                .workflowTitle(model.getWorkflowTitle())
                .workflowVersion(model.getWorkflowVersion())
                .sessionId(model.getSessionId())
                .turnId(model.getTurnId())
                .entryNodeId(model.getEntryNodeId())
                .currentNodeId(model.getCurrentNodeId())
                .status(model.getStatus().name())
                .inputTokens(model.getInputTokens())
                .outputTokens(model.getOutputTokens())
                .durationMs(model.getDurationMs())
                .version(model.getVersion())
                .startAt(model.getStartAt())
                .endAt(model.getEndAt())
                .createAt(model.getCreateAt())
                .updateAt(model.getUpdateAt())
                .build();
    }
}
