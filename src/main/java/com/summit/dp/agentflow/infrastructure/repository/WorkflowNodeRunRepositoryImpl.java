package com.summit.dp.agentflow.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.summit.ddd.infrastructure.repository.AbstractRepository;
import com.summit.dp.agentflow.domain.model.WorkflowNodeContent;
import com.summit.dp.agentflow.domain.model.WorkflowNodeRun;
import com.summit.dp.agentflow.domain.model.WorkflowNodeRunStatus;
import com.summit.dp.agentflow.domain.repository.WorkflowNodeRunRepository;
import com.summit.dp.agentflow.infrastructure.persistence.mapper.WorkflowNodeRunMapper;
import com.summit.dp.agentflow.infrastructure.persistence.po.WorkflowNodeRunPO;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

/** 节点运行实例仓储：H2 行表，按所属运行实例成组读写。 */
@Repository
public class WorkflowNodeRunRepositoryImpl extends AbstractRepository<WorkflowNodeRun, WorkflowNodeRunPO, Long>
        implements WorkflowNodeRunRepository {

    private final WorkflowNodeRunMapper mapper;

    public WorkflowNodeRunRepositoryImpl(WorkflowNodeRunMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    protected BaseMapper<WorkflowNodeRunPO> mapper() {
        return mapper;
    }

    @Override
    public List<WorkflowNodeRun> findByRunId(long workflowRuntimeId) {
        return findListBy(new LambdaQueryWrapper<WorkflowNodeRunPO>()
                .eq(WorkflowNodeRunPO::getWorkflowRuntimeId, workflowRuntimeId)
                .orderByAsc(WorkflowNodeRunPO::getSortOrder)
                .orderByAsc(WorkflowNodeRunPO::getId));
    }

    @Override
    public void deleteByRunId(long workflowRuntimeId) {
        mapper.delete(new LambdaQueryWrapper<WorkflowNodeRunPO>()
                .eq(WorkflowNodeRunPO::getWorkflowRuntimeId, workflowRuntimeId));
    }

    @Override
    public void deleteBySessionIds(Collection<Long> sessionIds) {
        if (sessionIds == null || sessionIds.isEmpty()) {
            return;
        }
        mapper.delete(new LambdaQueryWrapper<WorkflowNodeRunPO>().in(WorkflowNodeRunPO::getSessionId, sessionIds));
    }

    @Override
    public int interruptUnfinishedByRunIds(Collection<Long> runIds, Instant now) {
        if (runIds == null || runIds.isEmpty()) {
            return 0;
        }
        return mapper.update(null, new LambdaUpdateWrapper<WorkflowNodeRunPO>()
                .in(WorkflowNodeRunPO::getWorkflowRuntimeId, runIds)
                .in(WorkflowNodeRunPO::getStatus, WorkflowNodeRunStatus.PREPARED.name(),
                        WorkflowNodeRunStatus.RUNNING.name(), WorkflowNodeRunStatus.SUSPENDED.name(),
                        WorkflowNodeRunStatus.AWAITING_JUDGE_DECISION.name())
                .set(WorkflowNodeRunPO::getStatus, WorkflowNodeRunStatus.INTERRUPTED.name())
                .set(WorkflowNodeRunPO::getEndAt, now)
                .set(WorkflowNodeRunPO::getUpdateAt, now)
                .setSql("version = version + 1"));
    }

    @Override
    public int cancelUnfinishedByRunId(long workflowRuntimeId, Instant now) {
        return mapper.update(null, new LambdaUpdateWrapper<WorkflowNodeRunPO>()
                .eq(WorkflowNodeRunPO::getWorkflowRuntimeId, workflowRuntimeId)
                .in(WorkflowNodeRunPO::getStatus, WorkflowNodeRunStatus.PREPARED.name(),
                        WorkflowNodeRunStatus.RUNNING.name(), WorkflowNodeRunStatus.SUSPENDED.name(),
                        WorkflowNodeRunStatus.AWAITING_JUDGE_DECISION.name())
                .set(WorkflowNodeRunPO::getStatus, WorkflowNodeRunStatus.CANCELLED.name())
                .set(WorkflowNodeRunPO::getEndAt, now)
                .set(WorkflowNodeRunPO::getUpdateAt, now)
                .setSql("version = version + 1"));
    }

    @Override
    protected WorkflowNodeRun toModel(WorkflowNodeRunPO po) {
        return WorkflowNodeRun.builder()
                .id(po.getId())
                .workflowRuntimeId(po.getWorkflowRuntimeId())
                .sessionId(po.getSessionId())
                .turnId(po.getTurnId())
                .templateNodeId(po.getTemplateNodeId())
                .subSessionId(po.getSubSessionId())
                .content(new WorkflowNodeContent(po.getAgentId(), po.getAgentName(), po.getTitle(), po.getTask(),
                        po.getNextIdIfSuccess(), po.getNextIdIfFail(),
                        valueOf(po.getSortOrder()), valueOf(po.getPosX()), valueOf(po.getPosY())))
                .status(WorkflowNodeRunStatus.parse(po.getStatus()))
                .execCount(po.getExecCount() == null ? 0 : po.getExecCount())
                .output(po.getOutput())
                .errMsg(po.getErrMsg())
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
    protected WorkflowNodeRunPO toPO(WorkflowNodeRun model) {
        WorkflowNodeContent content = model.getContent();
        return WorkflowNodeRunPO.builder()
                .id(model.getId())
                .workflowRuntimeId(model.getWorkflowRuntimeId())
                .sessionId(model.getSessionId())
                .turnId(model.getTurnId())
                .templateNodeId(model.getTemplateNodeId())
                .subSessionId(model.getSubSessionId())
                .agentId(content.agentId())
                .agentName(content.agentName())
                .title(content.title())
                .task(content.task())
                .nextIdIfSuccess(content.nextIdIfSuccess())
                .nextIdIfFail(content.nextIdIfFail())
                .sortOrder(content.sortOrder())
                .posX(content.posX())
                .posY(content.posY())
                .status(model.getStatus().name())
                .execCount(model.getExecCount())
                .output(model.getOutput())
                .errMsg(model.getErrMsg())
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

    private int valueOf(Integer value) {
        return value == null ? 0 : value;
    }
}
