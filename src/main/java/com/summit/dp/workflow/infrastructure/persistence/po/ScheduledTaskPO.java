package com.summit.dp.workflow.infrastructure.persistence.po;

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
 * 定时任务持久化对象（映射表 {@code scheduled_task}）。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("scheduled_task")
public class ScheduledTaskPO {

    @TableId(type = IdType.INPUT)
    private Long id;

    @TableField(value = "title", updateStrategy = FieldStrategy.ALWAYS)
    private String title;

    @TableField(value = "input_text", jdbcType = JdbcType.CLOB, typeHandler = LargeTextTypeHandler.class)
    private String inputText;

    @TableField(value = "attachments", jdbcType = JdbcType.CLOB, typeHandler = LargeTextTypeHandler.class)
    private String attachments;

    @TableField(value = "model_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long modelId;

    @TableField(value = "agent_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long agentId;

    @TableField(value = "workspace_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long workspaceId;

    @TableField("permission_mode")
    private String permissionMode;

    @TableField("interval_ms")
    private Long intervalMs;

    @TableField("retry_interval_percent")
    private Integer retryIntervalPercent;

    @TableField(value = "target_success_count", updateStrategy = FieldStrategy.ALWAYS)
    private Integer targetSuccessCount;

    @TableField("success_count")
    private Integer successCount;

    @TableField("max_consecutive_retries")
    private Integer maxConsecutiveRetries;

    @TableField("consecutive_retry_count")
    private Integer consecutiveRetryCount;

    @TableField("status")
    private String status;

    @TableField(value = "current_execution_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long currentExecutionId;

    @TableField(value = "current_session_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long currentSessionId;

    @TableField(value = "last_run_status", updateStrategy = FieldStrategy.ALWAYS)
    private String lastRunStatus;

    @TableField(value = "last_session_id", updateStrategy = FieldStrategy.ALWAYS)
    private Long lastSessionId;

    @TableField(value = "last_error", updateStrategy = FieldStrategy.ALWAYS)
    private String lastError;

    @TableField(value = "next_run_at", updateStrategy = FieldStrategy.ALWAYS)
    private Instant nextRunAt;

    @TableField(value = "last_started_at", updateStrategy = FieldStrategy.ALWAYS)
    private Instant lastStartedAt;

    @TableField(value = "last_finished_at", updateStrategy = FieldStrategy.ALWAYS)
    private Instant lastFinishedAt;

    @TableField("created_at")
    private Instant createdAt;

    @TableField("updated_at")
    private Instant updatedAt;
}
