package com.summit.dp.workflow.infrastructure.tools.arguments;

import com.fasterxml.jackson.annotation.JsonAlias;
import lombok.Data;

/**
 * {@code delete_scheduled_task} 的参数：只按任务标识定位。
 *
 * <p>删除会连带清理该任务派生的全部审计会话，因此不提供「按标题猜」之类的宽松入口 ——
 * 猜错的代价是删掉另一个任务的执行历史，且不可恢复。</p>
 */
@Data
public class DeleteScheduledTaskArgument {

    @JsonAlias("task_id")
    private Long taskId;
}
