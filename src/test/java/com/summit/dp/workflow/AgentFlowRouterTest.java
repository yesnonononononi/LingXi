package com.summit.dp.workflow;

import com.summit.dp.agentflow.application.vo.WorkflowNodeRunVO;
import com.summit.dp.agentflow.domain.model.WorkflowRunStatus;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.workflow.application.agentflow.AgentFlowGraph;
import com.summit.dp.workflow.application.agentflow.AgentFlowRoute;
import com.summit.dp.workflow.application.agentflow.AgentFlowRouter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 冻结节点图与去向判定的定点验证：悬空指针被拒、成败分支选路、两道防死循环预算。
 *
 * <p>只压纯函数，不拉模型、不落库：预算数字与选路是这条流水线唯一可能「停不下来」的地方，
 * 它俩错了整条运行要么死在半路、要么转圈烧钱。</p>
 */
class AgentFlowRouterTest {

    private static final long RUN_ID = 1L;

    @Test
    @DisplayName("尾节点通过即收口为成功，失败且无失败分支即收口为失败")
    void endsRunWhenBranchHasNoTarget() {
        AgentFlowGraph graph = AgentFlowGraph.of(List.of(
                node(100L, 1L, "收尾节点", null, null, 1)));

        AgentFlowRoute passed = AgentFlowRouter.next(graph, graph.requireEntry(100L), true, 1);
        assertTrue(passed.finished());
        assertEquals(WorkflowRunStatus.SUCCEEDED, passed.terminal());
        assertNull(passed.reason(), "正常走完不该带收口原因");

        AgentFlowRoute failed = AgentFlowRouter.next(graph, graph.requireEntry(100L), false, 1);
        assertEquals(WorkflowRunStatus.FAILED, failed.terminal());
    }

    @Test
    @DisplayName("失败分支可以回环到修复节点，成功分支照常往下走")
    void failureBranchLoopsBackToRepairNode() {
        AgentFlowGraph graph = AgentFlowGraph.of(List.of(
                node(100L, 1L, "实现", 2L, 2L, 1),
                node(200L, 2L, "修复", 1L, null, 0)));

        AgentFlowRoute repair = AgentFlowRouter.next(graph, graph.requireEntry(100L), false, 1);
        assertEquals(200L, repair.next().id(), "失败要走到失败分支指定的节点");
        assertEquals(2L, repair.next().templateNodeId(), "后继按模板节点标识解析");

        // 修复节点成功后回到「实现」重跑：这是回环，也是模板允许的唯一形态
        AgentFlowRoute again = AgentFlowRouter.next(graph, repair.next(), true, 2);
        assertEquals(100L, again.next().id());
    }

    @Test
    @DisplayName("单节点执行次数触顶后整条运行收口为失败，并写清是回环次数用尽")
    void nodeExecutionBudgetEndsRun() {
        AgentFlowGraph graph = AgentFlowGraph.of(List.of(
                node(100L, 1L, "实现", null, 2L, 1),
                node(200L, 2L, "修复", 1L, null, AgentFlowRouter.MAX_NODE_EXEC_COUNT)));

        AgentFlowRoute route = AgentFlowRouter.next(graph, graph.requireEntry(100L), false, 1);
        assertTrue(route.finished());
        assertEquals(WorkflowRunStatus.FAILED, route.terminal());
        assertTrue(route.reason().contains("回环次数"), route.reason());
    }

    @Test
    @DisplayName("总步数触顶后收口为失败：多节点乒乓互跳也停得下来")
    void totalStepBudgetEndsRun() {
        AgentFlowGraph graph = AgentFlowGraph.of(List.of(
                node(100L, 1L, "实现", 2L, null, 1),
                node(200L, 2L, "自检", 1L, null, 1)));

        AgentFlowRoute route = AgentFlowRouter.next(graph, graph.requireEntry(100L), true,
                AgentFlowRouter.MAX_TOTAL_STEPS);
        assertTrue(route.finished());
        assertEquals(WorkflowRunStatus.FAILED, route.terminal());
        assertTrue(route.reason().contains("最大步数"), route.reason());

        // 刚好在第 MAX_TOTAL_STEPS 步走完尾节点：没有下一跳要走，应正常收口为成功而不是误报超步数
        AgentFlowGraph terminalAtCap = AgentFlowGraph.of(List.of(
                node(200L, 2L, "收尾", null, null, 1)));
        AgentFlowRoute completedAtCap = AgentFlowRouter.next(terminalAtCap, terminalAtCap.requireEntry(200L),
                true, AgentFlowRouter.MAX_TOTAL_STEPS);
        assertTrue(completedAtCap.finished());
        assertEquals(WorkflowRunStatus.SUCCEEDED, completedAtCap.terminal());
    }

    @Test
    @DisplayName("冻结图自检：悬空后继与自指都在启动前被拒")
    void graphRejectsDanglingAndSelfLoop() {
        ClientException dangling = assertThrows(ClientException.class, () -> AgentFlowGraph.of(List.of(
                node(100L, 1L, "实现", 999L, null, 0))));
        assertTrue(dangling.getMessage().contains("后继不在本次运行的节点集合里"), dangling.getMessage());

        ClientException selfLoop = assertThrows(ClientException.class, () -> AgentFlowGraph.of(List.of(
                node(100L, 1L, "实现", null, 1L, 0))));
        assertTrue(selfLoop.getMessage().contains("不能指向自己"), selfLoop.getMessage());
    }

    private static WorkflowNodeRunVO node(long nodeRunId, long templateNodeId, String title,
                                          Long nextIfSuccess, Long nextIfFail, int execCount) {
        return new WorkflowNodeRunVO(nodeRunId, RUN_ID, 700L, null, templateNodeId, 11L, "执行者",
                title, "任务正文", null, nextIfSuccess, nextIfFail, 0, 0, 0,
                "PREPARED", execCount, null, null, 0L, 0L, null, 1,
                null, null, null, null, null);
    }
}
