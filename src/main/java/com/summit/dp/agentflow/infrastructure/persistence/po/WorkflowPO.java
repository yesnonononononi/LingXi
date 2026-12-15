package com.summit.dp.agentflow.infrastructure.persistence.po;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.List;

/**
 * 工作流模板的 JSON 记录（{@code config/workflows.json} 里的一个元素）。
 *
 * <p>节点内嵌在模板记录里：读一份模板就是一次原子读写，拆成两个文件再也拿不到「整份模板」
 * 的一致性，节点记录里因此没有 {@code workflow_id} —— 归属由外层记录给出。</p>
 */
@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
public class WorkflowPO {
    private Long id;
    private String title;
    private String description;
    private Long entryNodeId;
    private Integer runCount;
    private Integer templateVersion;
    private List<WorkflowNodePO> nodes;
    private Instant createAt;
    private Instant updateAt;
}
