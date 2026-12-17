package com.summit.dp.agentflow.infrastructure.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.ddd.infrastructure.repository.AbstractRepository;
import com.summit.dp.agentflow.domain.model.WorkflowRequirement;
import com.summit.dp.agentflow.domain.model.WorkflowRun;
import com.summit.dp.agentflow.domain.model.WorkflowRunStatus;
import com.summit.dp.agentflow.domain.repository.WorkflowRunRepository;
import com.summit.dp.agentflow.infrastructure.persistence.mapper.WorkflowRunMapper;
import com.summit.dp.agentflow.infrastructure.persistence.po.WorkflowRunPO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;

/** 工作流运行实例仓储：H2 行表，需求描述整份 JSON 读写。 */
@Repository
public class WorkflowRunRepositoryImpl extends AbstractRepository<WorkflowRun, WorkflowRunPO, Long>
        implements WorkflowRunRepository {

    private final WorkflowRunMapper mapper;
    private final ObjectMapper objectMapper;

    @Autowired
    public WorkflowRunRepositoryImpl(WorkflowRunMapper mapper, ObjectMapper objectMapper) {
        this.mapper = mapper;
        this.objectMapper = objectMapper;
    }

    /** 仅传 Mapper 的装配入口：单测直接拿 Mapper 建仓储，不拉 Spring 上下文。 */
    public WorkflowRunRepositoryImpl(WorkflowRunMapper mapper) {
        this(mapper, new ObjectMapper());
    }

    @Override
    protected BaseMapper<WorkflowRunPO> mapper() {
        return mapper;
    }

    @Override
    public List<WorkflowRun> search(Long workspaceId, Long workflowId, String status, int limit) {
        return findListBy(new LambdaQueryWrapper<WorkflowRunPO>()
                .eq(workspaceId != null, WorkflowRunPO::getWorkspaceId, workspaceId)
                .eq(workflowId != null, WorkflowRunPO::getWorkflowId, workflowId)
                .eq(status != null, WorkflowRunPO::getStatus, status)
                .orderByDesc(WorkflowRunPO::getCreateAt)
                .orderByDesc(WorkflowRunPO::getId)
                .last("LIMIT " + Math.max(limit, 1)));
    }

    @Override
    public void deleteById(long id) {
        mapper.deleteById(id);
    }

    @Override
    public boolean hasUnfinishedByWorkspace(long workspaceId) {
        return mapper.selectCount(new LambdaQueryWrapper<WorkflowRunPO>()
                .eq(WorkflowRunPO::getWorkspaceId, workspaceId)
                .in(WorkflowRunPO::getStatus, WorkflowRunStatus.PREPARED.name(),
                        WorkflowRunStatus.RUNNING.name(), WorkflowRunStatus.SUSPENDED.name())) > 0;
    }

    @Override
    public int detachWorkspace(long workspaceId) {
        return mapper.update(null, new LambdaUpdateWrapper<WorkflowRunPO>()
                .eq(WorkflowRunPO::getWorkspaceId, workspaceId)
                .set(WorkflowRunPO::getWorkspaceId, null));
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
                .requirement(readRequirement(po.getRequirement()))
                .workspaceId(po.getWorkspaceId())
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
                .requirement(writeRequirement(model.getRequirement()))
                .workspaceId(model.getWorkspaceId())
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

    /** 需求描述序列化：未填写（历史运行）存 {@code NULL}，不存一个空对象冒充「填过」。 */
    private String writeRequirement(WorkflowRequirement requirement) {
        if (requirement == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(requirement);
        } catch (JsonProcessingException error) {
            throw new IllegalStateException("序列化工作流运行需求描述失败: " + error.getOriginalMessage(), error);
        }
    }

    private WorkflowRequirement readRequirement(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, WorkflowRequirement.class);
        } catch (JsonProcessingException error) {
            // 列里的 JSON 只由 writeRequirement 写入，读不出来说明数据本身坏了，
            // 按未填写降级会让节点与裁判静悄悄地丢掉需求，所以当场报错。
            throw new IllegalStateException("读取工作流运行需求描述失败: " + error.getOriginalMessage(), error);
        }
    }
}
