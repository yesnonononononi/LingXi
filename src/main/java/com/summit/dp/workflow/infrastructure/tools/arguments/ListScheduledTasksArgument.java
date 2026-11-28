package com.summit.dp.workflow.infrastructure.tools.arguments;

import lombok.Data;

/**
 * {@code list_scheduled_tasks} 的参数。
 *
 * <p>全部可选：默认列出全部任务的摘要。{@code status} 用于只看某一类任务（如只看 ACTIVE），
 * {@code limit} 约束回执条数，避免任务多到把回执撑爆。</p>
 */
@Data
public class ListScheduledTasksArgument {

    /** 调度生命周期状态：ACTIVE / PAUSED / COMPLETED，省略即全部。 */
    private String status;
    private Integer limit;
}
