package com.summit.dp.workflow.application.agentflow;

import com.summit.dp.agentflow.application.vo.WorkflowNodeRunVO;
import com.summit.dp.agentflow.domain.model.WorkflowRequirement;
import com.summit.dp.workflow.infrastructure.agentflow.AgentFlowNodeResult;
import com.summit.dp.workflow.infrastructure.agentflow.ReviewRequest;

/**
 * 工作流提示词渲染：把运行与节点的冻结事实拼成节点输入正文与只读裁判请求。
 *
 * <p><b>只渲染，不碰状态与库</b>：同一份节点事实要分别落到「执行者读的输入」与「裁判读的准则」两处，
 * 口径一旦分家，裁判就会按自己脑补的标准验收。所以同一段文案只在这里写一次，
 * 调度方（{@link AgentFlowRunner}）只负责把渲染结果交给执行器或裁判。</p>
 */
final class AgentFlowPromptComposer {

    /** 注入到下游节点输入里的产出摘要上限：够看清结论，不至于把上游长输出整篇灌进来。 */
    private static final int NOTE_CHARS = 1500;

    private AgentFlowPromptComposer() {
    }

    /**
     * 节点输入正文：本次需求 + 上游事实 + 本节点主线任务 + 运行上下文。
     *
     * <p>需求放最前：它是本次运行要达成的目标，后面三段都是围绕它的事实与执行说明。
     *
     * <p>上游只给摘要不给全量历史：节点之间靠这份显式事实接力，聊天历史彼此隔离，
     * 否则回环一次就把两轮的上下文叠成四轮。
     *
     * <p>各段各自起头标注：上游与运行上下文是事实，节点任务才是要干的事；
     * 不标注的话模型分不清哪段是新任务、哪段是上下文。
     */
    static String nodeInput(WorkflowNodeRunVO node, String upstreamNote, int steps,
                            WorkflowRequirement requirement) {
        StringBuilder text = new StringBuilder();
        if (requirement != null) {
            text.append(requirement.toPromptBlock()).append("\n\n");
        }
        if (upstreamNote != null && !upstreamNote.isBlank()) {
            text.append(upstreamNote).append("\n\n");
        }
        text.append("【节点任务】下面是本节点要完成的主线任务，其余带【…】标题的段落是上下文事实，不是新任务：\n")
                .append(node.task());
        text.append("\n\n【运行上下文】这是工作流节点执行，本次运行已走 ").append(steps)
                .append(" 步；工作区与权限档位取自本次运行的目标工作区。");
        return text.toString();
    }

    /** 通过的上游节点摘要。 */
    static String successNote(WorkflowNodeRunVO node) {
        return "【上游节点产出】节点「" + node.title() + "」已通过\n" + excerpt(node.output());
    }

    /** 失败回跳的上游说明：显式标注从失败重试，带上失败原因与该节点的关键产出。 */
    static String failureNote(WorkflowNodeRunVO node, String errMsg) {
        StringBuilder note = new StringBuilder();
        note.append("[RETRY FROM FAILURE] 节点「").append(node.title()).append("」未通过\n失败原因：")
                .append(excerpt(errMsg));
        if (node.output() != null && !node.output().isBlank()) {
            note.append("\n该节点关键产出：").append(excerpt(node.output()));
        }
        return note.toString();
    }

    /**
     * 只读裁判请求：验收准则 = 节点自身的任务口径 + 本次用户需求，自定义验收标准另走一栏：
     * 裁判不能只拿节点任务自己脑补标准，「做到了没有」也由用户说了算。
     */
    static ReviewRequest reviewRequest(AgentFlowGraph graph, WorkflowNodeRunVO node,
                                       AgentFlowNodeResult result, WorkflowRequirement requirement) {
        String criteria = node.title() + "\n" + node.task();
        if (requirement != null) {
            criteria = criteria + "\n\n" + requirement.toPromptBlock();
        }
        return new ReviewRequest(
                criteria,
                node.acceptanceCriteria(),
                branchHint(graph, node),
                result.output(),
                result.evidenceSummary(),
                result.modelId());
    }

    /** 成功/失败分支的参照描述：让裁判知道它这一票会把节点送去哪里。 */
    private static String branchHint(AgentFlowGraph graph, WorkflowNodeRunVO node) {
        return "通过则进入：" + describe(graph.findByTemplateId(node.nextIdIfSuccess()))
                + "；不通过则进入：" + describe(graph.findByTemplateId(node.nextIdIfFail()));
    }

    private static String describe(WorkflowNodeRunVO node) {
        return node == null ? "（无后继节点，运行就此收口）" : "「" + node.title() + "」" + node.task();
    }

    private static String excerpt(String value) {
        if (value == null || value.isBlank()) {
            return "（无）";
        }
        String text = value.strip();
        return text.length() <= NOTE_CHARS ? text : text.substring(0, NOTE_CHARS) + "…";
    }
}
