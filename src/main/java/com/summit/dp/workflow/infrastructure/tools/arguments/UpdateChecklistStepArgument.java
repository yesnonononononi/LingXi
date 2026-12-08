package com.summit.dp.workflow.infrastructure.tools.arguments;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.summit.dp.checklist.application.ChecklistCommand.StepStatusUpdate;
import lombok.Data;

import java.util.List;

/**
 * update_checklist_step 的参数。
 *
 * <p>{@code checklistId} 可选：给出时按标识定位并校验归属，省略时用当前会话的活动清单。
 * 步骤标识必须来自工具上一次返回的权威快照，不接受临时自造 ID。</p>
 */
@Data
public class UpdateChecklistStepArgument {

    @JsonAlias("checklist_id")
    private Long checklistId;
    @JsonAlias("step_id")
    private Long stepId;
    /** 状态回退保留原步骤标识。 */
    private String status;
    /** 与当前步骤的结果一起提交，省去单独启动下一步的调用。 */
    @JsonAlias("continue_next_step")
    private boolean continueNextStep;
    private List<StepStatusUpdate> updates;
}
