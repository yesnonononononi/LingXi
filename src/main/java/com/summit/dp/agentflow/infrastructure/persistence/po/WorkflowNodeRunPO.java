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
 * 节点运行实例（表 {@code workflow_node_runtime}）。
 *
 * <p>{@code task} / {@code acceptance_criteria} / {@code output} / {@code err_msg} 是 CLOB 列，必须挂
 * {@link LargeTextTypeHandler}，否则大文本会按有界 VARCHAR 读写；可空列一律 {@code FieldStrategy.ALWAYS}，
 * 重试成功后 {@code err_msg} 才清得掉。</p>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("workflow_node_runtime")
public class WorkflowNodeRunPO {

    @TableId(type = IdType.INPUT)
    private Long id;

    private Long workflowRuntimeId;
    private Long sessionId;

    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long turnId;

    private Long templateNodeId;

    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long subSessionId;

    private Long agentId;

    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String agentName;

    private String title;

    @TableField(jdbcType = JdbcType.CLOB, typeHandler = LargeTextTypeHandler.class)
    private String task;

    /** 自定义验收标准：只交给只读审查裁判，长度由用户输入决定，和 task 一样进 CLOB。 */
    @TableField(jdbcType = JdbcType.CLOB, typeHandler = LargeTextTypeHandler.class,
            updateStrategy = FieldStrategy.ALWAYS)
    private String acceptanceCriteria;

    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long nextIdIfSuccess;

    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long nextIdIfFail;

    private Integer sortOrder;
    private Integer posX;
    private Integer posY;
    private String status;
    private Integer execCount;

    @TableField(value = "`output`", jdbcType = JdbcType.CLOB, typeHandler = LargeTextTypeHandler.class,
            updateStrategy = FieldStrategy.ALWAYS)
    private String output;

    @TableField(jdbcType = JdbcType.CLOB, typeHandler = LargeTextTypeHandler.class,
            updateStrategy = FieldStrategy.ALWAYS)
    private String errMsg;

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
