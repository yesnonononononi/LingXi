package com.summit.dp.agentflow.domain.model;

import com.summit.dp.shared.exception.ClientException;

import java.util.List;

/**
 * 一次运行的用户需求描述：启动请求填写的原始需求，启动即冻结进运行实例。
 *
 * <p><b>为什么落在运行而不是模板</b>：模板是可复用的角色编排，需求是一次性的目标；
 * 同一份模板换一份需求就是一次新运行，模板本身不该为了某一次的具体需求被改写。</p>
 *
 * <p>校验与归一放在记录自身：启动入口与冻结副本两条路径进来过的是同一道口径。</p>
 *
 * @param goal         需求描述（目标）；必填
 * @param scope        影响范围（期望改造范围），可为空
 * @param deliverables 期望产出，可为空
 * @param constraints  约束条件，可为空
 * @param attachments  附件地址（文件或图片路径），可为空
 */
public record WorkflowRequirement(String goal, String scope, String deliverables, String constraints,
                                  List<String> attachments) {

    public WorkflowRequirement {
        if (goal == null || goal.isBlank()) {
            throw new ClientException("需求描述不能为空");
        }
        goal = goal.strip();
        scope = stripToNull(scope);
        deliverables = stripToNull(deliverables);
        constraints = stripToNull(constraints);
        attachments = attachments == null
                ? List.of()
                : attachments.stream()
                        .filter(item -> item != null && !item.isBlank())
                        .map(String::strip)
                        .toList();
    }

    /** 空白选填项落成 {@code null}：渲染时才能凭空值直接省掉那一段，不用再判一次空白。 */
    private static String stripToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    /**
     * 需求段落正文，节点输入与只读裁判共用同一份渲染：两处口径不一致时，裁判会按自己脑补的标准验收。
     *
     * <p>空选填项不输出：宁可少一段，也不给模型一串空洞的「无」去猜意思。</p>
     *
     * @return 以【用户需求】起头的段落文本
     */
    public String toPromptBlock() {
        StringBuilder text = new StringBuilder("【用户需求】这是本次运行的原始需求，节点产出必须满足它：\n")
                .append(goal);
        appendSection(text, "影响范围", scope);
        appendSection(text, "期望产出", deliverables);
        appendSection(text, "约束条件", constraints);
        if (!attachments.isEmpty()) {
            text.append("\n附件（工作区内路径，可用文件工具读取）：");
            attachments.forEach(path -> text.append("\n- ").append(path));
        }
        return text.toString();
    }

    private static void appendSection(StringBuilder text, String title, String value) {
        if (value != null) {
            text.append("\n").append(title).append("：").append(value);
        }
    }
}
