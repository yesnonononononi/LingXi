package com.summit.dp.agentflow.infrastructure.persistence.po;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.summit.dp.shared.persistence.handler.LargeTextTypeHandler;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.apache.ibatis.type.JdbcType;

import java.time.Instant;

/**
 * 工作流运行实例（表 {@code workflow_runtime}）。
 *
 * <p>可空列一律 {@code FieldStrategy.ALWAYS}：指针、耗时与起止时间都可能从有值回到空，
 * 默认策略会跳过 null 字段，旧值就永远留在库里。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("workflow_runtime")
public class WorkflowRunPO {

    @TableId(type = IdType.INPUT)
    private Long id;

    private Long workflowId;
    private String workflowTitle;
    private Integer workflowVersion;

    /** 需求描述 JSON（领域 `WorkflowRequirement`）：启动即冻结，H2 侧 CLOB。 */
    @TableField(jdbcType = JdbcType.CLOB, typeHandler = LargeTextTypeHandler.class)
    private String requirement;

    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long workspaceId;

    private Long sessionId;

    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long turnId;

    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long entryNodeId;

    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long currentNodeId;

    private String status;
    private Long inputTokens;
    private Long outputTokens;

    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long durationMs;

    private Integer version;

    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Instant startAt;

    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Instant endAt;

    private Instant createAt;
    private Instant updateAt;
}
