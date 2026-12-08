package com.summit.dp.workflow.infrastructure.tools.arguments;

import com.fasterxml.jackson.annotation.JsonAlias;
import lombok.Data;

/**
 * {@code update_scheduled_task} 的参数：字段全部可省略，省略即保留任务现值。
 *
 * <p>补丁语义而非整体覆盖：模型只改一个标题时不该被迫重述调度与指令，更不该因为漏填
 * 权限档位把任务从完全访问悄悄降成只读。切换调度类型必须给全新参数，那部分由
 * {@code ScheduledTaskService} 的调度解析统一判定，工具不复制第二份口径。</p>
 *
 * <p>与创建工具一致，不暴露权限档位、模型、Agent 与工作区：身份随任务创建时固化，
 * 让模型改写无人值守任务的权限等于给它自己提权。</p>
 */
@Data
public class UpdateScheduledTaskArgument {

    @JsonAlias("task_id")
    private Long taskId;
    private String title;
    @JsonAlias("input_text")
    private String inputText;
    @JsonAlias("schedule_type")
    private String scheduleType;
    private IntervalArgument interval;
    @JsonAlias("cron_expression")
    private String cronExpression;
    private String timezone;
    @JsonAlias("target_success_count")
    private Integer targetSuccessCount;
    @JsonAlias("max_consecutive_retries")
    private Integer maxConsecutiveRetries;
    @JsonAlias("retry_interval_percent")
    private Integer retryIntervalPercent;
    @JsonAlias("run_immediately")
    private Boolean runImmediately;
}
