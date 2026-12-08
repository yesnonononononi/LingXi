package com.summit.dp.checklist.application;

import com.fasterxml.jackson.annotation.JsonAlias;
import lombok.Builder;
import lombok.Data;

import java.util.List;

/**
 * 清单写操作的统一入参。
 *
 * <p>四个工具的参数形状不同，但落点都是同一套聚合事务，所以用一条命令承载；
 * 每个静态工厂只填自己那几个字段，读起来等价于四个专用命令，却不需要四个几乎相同的类。</p>
 *
 * <p>会话归属与执行标识<b>不</b>从这里进来：它们只由工具执行上下文解析，
 * 模型既不能指定也不能覆盖。</p>
 */
@Data
@Builder
public class ChecklistCommand {

    /** 会话标识：由工具执行上下文解析后填入 */
    private Long sessionId;
    /** 创建者 Agent：仅记录 */
    private Long agentId;

    /** 新建清单的标题 */
    private String title;
    /** 新建清单的步骤内容，按数组顺序 */
    private List<String> steps;

    /** 目标清单标识；为空时按会话内当前活动清单定位 */
    private Long checklistId;
    /** 目标步骤标识 */
    private Long stepId;
    /** 目标状态：明确开始或真实结果。 */
    private String status;
    /** 上报结果后按现有顺序继续下一步，默认不启动。 */
    private boolean continueNextStep;
    /** 同一阶段确认的多个步骤状态。 */
    private List<StepStatusUpdate> updates;

    /** 修改后的新标题，null 表示不改 */
    private String newTitle;
    /** 步骤内容补丁：显式给出 stepId → 新内容 */
    private List<StepContent> stepContents;
    /** 追加的新步骤内容 */
    private List<String> addedSteps;
    /** 要删除的步骤标识 */
    private List<Long> removedStepIds;
    /** 修改后的完整顺序；为空表示沿用现有顺序 */
    private List<Long> orderedStepIds;
    /** 删除前显式完成剩余步骤；默认保留原状态。 */
    private boolean completeOpenSteps;

    /** 步骤内容补丁项：标识稳定，文案可改。 */
    public record StepContent(Long stepId, String content) {
    }

    public record StepStatusUpdate(@JsonAlias("step_id") Long stepId, String status) {
    }

    /** 新建清单。 */
    public static ChecklistCommand create(long sessionId, Long agentId, String title, List<String> steps) {
        return ChecklistCommand.builder()
                .sessionId(sessionId).agentId(agentId).title(title).steps(steps)
                .build();
    }

    /** 上报开始或步骤结果。 */
    public static ChecklistCommand updateStep(long sessionId, Long checklistId, Long stepId, String status) {
        return updateStep(sessionId, checklistId, stepId, status, false);
    }

    /** 当前步骤结果与下一步开始必须由同一快照确认。 */
    public static ChecklistCommand updateStep(long sessionId, Long checklistId, Long stepId, String status,
                                              boolean continueNextStep) {
        return ChecklistCommand.builder()
                .sessionId(sessionId).checklistId(checklistId).stepId(stepId).status(status)
                .continueNextStep(continueNextStep)
                .build();
    }

    /** 结构修改补丁。 */
    public static ChecklistCommand modify(long sessionId, Long checklistId, String newTitle,
                                          List<StepContent> stepContents, List<String> addedSteps,
                                          List<Long> removedStepIds, List<Long> orderedStepIds) {
        return ChecklistCommand.builder()
                .sessionId(sessionId).checklistId(checklistId).newTitle(newTitle)
                .stepContents(stepContents).addedSteps(addedSteps)
                .removedStepIds(removedStepIds).orderedStepIds(orderedStepIds)
                .build();
    }

    /** 软删清单。 */
    public static ChecklistCommand delete(long sessionId, Long checklistId) {
        return delete(sessionId, checklistId, false);
    }

    /** 删除与剩余步骤的完成事实必须在同一事务落库。 */
    public static ChecklistCommand delete(long sessionId, Long checklistId, boolean completeOpenSteps) {
        return ChecklistCommand.builder()
                .sessionId(sessionId).checklistId(checklistId)
                .completeOpenSteps(completeOpenSteps)
                .build();
    }
}
