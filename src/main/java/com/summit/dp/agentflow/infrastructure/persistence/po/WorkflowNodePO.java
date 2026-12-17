package com.summit.dp.agentflow.infrastructure.persistence.po;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/** 工作流模板节点的 JSON 记录，内嵌在 {@link WorkflowPO} 里。 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkflowNodePO {
    private Long id;
    private Long agentId;
    private String agentName;
    private String title;
    private String task;
    private String acceptanceCriteria;
    private Long nextIdIfSuccess;
    private Long nextIdIfFail;
    private Integer sortOrder;
    private Integer posX;
    private Integer posY;
    private Integer version;
    private Instant createAt;
    private Instant updateAt;
}
