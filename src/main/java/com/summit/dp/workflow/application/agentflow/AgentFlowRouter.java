package com.summit.dp.workflow.application.agentflow;

import com.summit.dp.agentflow.application.vo.WorkflowNodeRunVO;
import com.summit.dp.agentflow.domain.model.WorkflowRunStatus;

/**
 * 一步执行之后的去向判定：成败分支选择与两道防死循环硬预算。
 *
 * <p><b>为什么集中在这一处</b>：分支选择、单节点回环上限与总步数上限被调度循环、界面展示和
 * 将来的取消逻辑各写一遍时，改一个数字必然漏一处。这里只有纯函数，预算数字也只在这里定义。</p>
 *
 * <p><b>为什么必须有硬预算</b>：失败分支允许跨节点回环（修复回跳），模板因此不再是无环图。
 * 「A 失败跳 B、B 失败跳 A」这种乒乓互跳不会自己停下来，只能靠次数收口：
 * 单节点最多执行 {@value #MAX_NODE_EXEC_COUNT} 次，一次运行最多走 {@value #MAX_TOTAL_STEPS} 步。</p>
 */
public final class AgentFlowRouter {

    /** 单个节点在一次运行里最多执行（含回环重跑）的次数。 */
    public static final int MAX_NODE_EXEC_COUNT = 3;

    /** 一次运行的总步数上限，防止多节点乒乓互跳耗尽预算。 */
    public static final int MAX_TOTAL_STEPS = 12;

    private AgentFlowRouter() {
    }

    /**
     * 决定下一步去哪，或者把整条运行收口。
     *
     * @param graph       本次运行的冻结节点图
     * @param current     刚出结论的节点（含它的最新执行次数）
     * @param passed      该节点是否通过
     * @param stepsTaken  这一步走完之后的累计步数
     */
    public static AgentFlowRoute next(AgentFlowGraph graph, WorkflowNodeRunVO current, boolean passed, int stepsTaken) {
        Long targetTemplateId = passed ? current.nextIdIfSuccess() : current.nextIdIfFail();
        if (targetTemplateId == null) {
            // 没配这条分支：通过就是走到尾节点收工，失败就是无人可修（即使刚好落在最后一步也不算超限）。
            return AgentFlowRoute.finish(passed ? WorkflowRunStatus.SUCCEEDED : WorkflowRunStatus.FAILED, null);
        }
        if (stepsTaken >= MAX_TOTAL_STEPS) {
            return AgentFlowRoute.finish(WorkflowRunStatus.FAILED,
                    "超出单次运行最大步数: " + MAX_TOTAL_STEPS);
        }
        WorkflowNodeRunVO target = graph.requireByTemplateId(targetTemplateId);
        if (target.execCount() >= MAX_NODE_EXEC_COUNT) {
            return AgentFlowRoute.finish(WorkflowRunStatus.FAILED,
                    "节点「" + target.title() + "」超出单节点最大执行/回环次数: " + MAX_NODE_EXEC_COUNT);
        }
        return AgentFlowRoute.to(target);
    }
}
