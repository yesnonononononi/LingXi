package com.summit.dp.agentflow.domain.model;

import lombok.Builder;
import lombok.Getter;

import java.time.Instant;
import java.util.Objects;

/** 工作流模板节点：一份执行任务与成功/失败后的跳转指针。 */
@Getter
public class WorkflowNode {

    private final Long id;
    private final WorkflowNodeContent content;
    private final int version;
    private final Instant createAt;
    private final Instant updateAt;

    @Builder
    private WorkflowNode(Long id, WorkflowNodeContent content, int version, Instant createAt, Instant updateAt) {
        this.id = Objects.requireNonNull(id, "工作流节点标识不能为空");
        this.content = Objects.requireNonNull(content, "工作流节点内容不能为空");
        this.version = Math.max(version, 1);
        this.createAt = Objects.requireNonNullElseGet(createAt, Instant::now);
        this.updateAt = Objects.requireNonNullElseGet(updateAt, () -> this.createAt);
    }

    /** 新建节点：第一版，创建与更新同一时刻。 */
    public static WorkflowNode create(long id, WorkflowNodeContent content, Instant now) {
        return new WorkflowNode(id, content, 1, now, now);
    }

    /** 内容是否与本节点一致：模板整份覆盖时，一致的节点原样沿用，版本与时间都不动。 */
    public boolean hasContent(WorkflowNodeContent other) {
        return content.equals(other);
    }

    /** 内容变更：身份与创建时间保持，版本递增。 */
    public WorkflowNode revised(WorkflowNodeContent replacement, Instant now) {
        return new WorkflowNode(id, replacement, version + 1, createAt, now);
    }
}
