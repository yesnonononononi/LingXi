package com.summit.dp.workflow.application.scheduled;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import com.summit.dp.shared.config.PlainLongSerializer;
import com.summit.dp.workflow.domain.scheduled.model.ScheduledTask;
import com.summit.dp.workflow.domain.scheduled.model.ScheduledTaskAttachment;
import lombok.Builder;
import lombok.Data;

import java.time.Instant;
import java.util.List;

/**
 * 定时任务视图对象。所有雪花 ID 按字符串序列化，间隔毫秒按数值序列化。
 */
@Data
@Builder
public class ScheduledTaskVO {

    @JsonSerialize(using = ToStringSerializer.class)
    private Long id;
    private String title;
    private String inputText;
    private List<ScheduledTaskAttachment> attachments;
    @JsonSerialize(using = ToStringSerializer.class)
    private Long modelId;
    @JsonSerialize(using = ToStringSerializer.class)
    private Long agentId;
    @JsonSerialize(using = ToStringSerializer.class)
    private Long workspaceId;
    private String permissionMode;

    @JsonSerialize(using = PlainLongSerializer.class)
    private long intervalMs;
    private int retryIntervalPercent;
    private Integer targetSuccessCount;
    private int successCount;
    private int maxConsecutiveRetries;
    private int consecutiveRetryCount;

    private String status;
    /**
     * 本刻是否有一次运行在途。执行态的唯一判据 —— {@link #status} 只表达调度生命周期
     * （ACTIVE / PAUSED / COMPLETED），两者可以同时成立（运行中暂停）。
     */
    private boolean running;
    @JsonSerialize(using = ToStringSerializer.class)
    private Long currentExecutionId;
    @JsonSerialize(using = ToStringSerializer.class)
    private Long currentSessionId;
    private String lastRunStatus;
    @JsonSerialize(using = ToStringSerializer.class)
    private Long lastSessionId;
    private String lastError;

    private Instant nextRunAt;
    private Instant lastStartedAt;
    private Instant lastFinishedAt;
    private Instant createdAt;
    private Instant updatedAt;

    public static ScheduledTaskVO from(ScheduledTask task) {
        return ScheduledTaskVO.builder()
                .id(task.getId())
                .title(task.getTitle())
                .inputText(task.getInputText())
                .attachments(task.getAttachments())
                .modelId(task.getModelId())
                .agentId(task.getAgentId())
                .workspaceId(task.getWorkspaceId())
                .permissionMode(task.getPermissionMode() == null ? "READ_ONLY_REVIEW" : task.getPermissionMode().name())
                .intervalMs(task.getIntervalMs())
                .retryIntervalPercent(task.getRetryIntervalPercent())
                .targetSuccessCount(task.getTargetSuccessCount())
                .successCount(task.getSuccessCount())
                .maxConsecutiveRetries(task.getMaxConsecutiveRetries())
                .consecutiveRetryCount(task.getConsecutiveRetryCount())
                .status(task.getStatus() == null ? "ACTIVE" : task.getStatus().name())
                .running(task.isRunning())
                .currentExecutionId(task.getCurrentExecutionId())
                .currentSessionId(task.getCurrentSessionId())
                .lastRunStatus(task.getLastRunStatus() == null ? null : task.getLastRunStatus().name())
                .lastSessionId(task.getLastSessionId())
                .lastError(task.getLastError())
                .nextRunAt(task.getNextRunAt())
                .lastStartedAt(task.getLastStartedAt())
                .lastFinishedAt(task.getLastFinishedAt())
                .createdAt(task.getCreatedAt())
                .updatedAt(task.getUpdatedAt())
                .build();
    }
}
