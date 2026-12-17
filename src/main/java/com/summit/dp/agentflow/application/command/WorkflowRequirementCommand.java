package com.summit.dp.agentflow.application.command;

import com.summit.dp.agentflow.domain.model.WorkflowRequirement;

import java.util.List;

/**
 * 运行需求描述命令：启动一次运行时随请求提交的需求表单。
 *
 * <p>命令只负责搬运表单字段，空白归一与必填判定全交给
 * {@link WorkflowRequirement} 记录自身，两道入口共用一套口径。</p>
 *
 * @param goal         需求描述（目标）；必填
 * @param scope        影响范围（期望改造范围），可为空
 * @param deliverables 期望产出，可为空
 * @param constraints  约束条件，可为空
 * @param attachments  附件地址（文件或图片路径），可为空
 */
public record WorkflowRequirementCommand(String goal, String scope, String deliverables, String constraints,
                                         List<String> attachments) {

    public WorkflowRequirement toRequirement() {
        return new WorkflowRequirement(goal, scope, deliverables, constraints, attachments);
    }
}
