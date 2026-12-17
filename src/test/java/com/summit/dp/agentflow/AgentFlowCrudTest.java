package com.summit.dp.agentflow;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.agent.application.service.AgentService;
import com.summit.dp.agent.application.vo.AgentVO;
import com.summit.dp.agentflow.application.command.WorkflowCommand;
import com.summit.dp.agentflow.application.command.WorkflowNodeCommand;
import com.summit.dp.agentflow.application.command.WorkflowNodeRunCommand;
import com.summit.dp.agentflow.application.command.WorkflowRunCreateCommand;
import com.summit.dp.agentflow.application.command.WorkflowRunProgressCommand;
import com.summit.dp.agentflow.application.service.WorkflowAgentGate;
import com.summit.dp.agentflow.application.service.impl.WorkflowRunServiceImpl;
import com.summit.dp.agentflow.application.service.impl.WorkflowServiceImpl;
import com.summit.dp.agentflow.application.vo.WorkflowNodeRunVO;
import com.summit.dp.agentflow.application.vo.WorkflowRunVO;
import com.summit.dp.agentflow.application.vo.WorkflowVO;
import com.summit.dp.agentflow.domain.model.WorkflowRequirement;
import com.summit.dp.agentflow.infrastructure.persistence.mapper.WorkflowNodeRunMapper;
import com.summit.dp.agentflow.infrastructure.persistence.mapper.WorkflowRunMapper;
import com.summit.dp.agentflow.infrastructure.repository.WorkflowNodeRunRepositoryImpl;
import com.summit.dp.agentflow.infrastructure.repository.WorkflowRepositoryImpl;
import com.summit.dp.agentflow.infrastructure.repository.WorkflowRunRepositoryImpl;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.support.H2TestDatabase;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 工作流四张表的落地验证：模板走 JSON 聚合、运行实例走 H2，两端都用真实仓储。
 *
 * <p>只压三件容易做错的事实：模板整份原子读写与版本递增、启动时节点被冻结且模板再改也不影响运行、
 * 删除运行实例连坐清节点。其余按项目公约不铺测试。</p>
 */
class AgentFlowCrudTest {

    /** 夹具验收标准：模板写盘与运行冻结两边都得原样带上。 */
    private static final String FROZEN_CRITERIA = "拆解产物里每个需求都有一条对应节点";

    @TempDir
    Path directory;

    private H2TestDatabase database;

    @AfterEach
    void cleanUp() {
        if (database != null) {
            database.shutdown();
            database = null;
        }
    }

    @Test
    @DisplayName("模板 JSON：重开文件后节点与指针齐全，更新只递增真正变动的节点版本")
    void templateAggregateRoundTripAndVersioning() {
        String path = directory.resolve("workflows.json").toString();
        WorkflowServiceImpl service = new WorkflowServiceImpl(new WorkflowRepositoryImpl(path), agentGate(11L, 12L));

        WorkflowVO created = service.create(new WorkflowCommand("发布流水线", "说明", null, List.of(
                new WorkflowNodeCommand(null, 11L, "执行者", "拆解需求", "先拆解再实现", "  单测全绿  ",
                        null, null, 0, 0, 0),
                node(null, 12L, "实现与自检", 1, "按拆解结果动手"))));
        Long firstId = created.nodes().get(0).id();
        Long secondId = created.nodes().get(1).id();
        assertEquals(1, created.templateVersion());
        assertEquals(0, created.runCount());

        // 入口指向第一节点，第二节点挂在它的成功分支上
        WorkflowVO linked = service.update(created.id(), new WorkflowCommand("发布流水线", "说明", firstId,
                List.of(new WorkflowNodeCommand(firstId, 11L, "执行者", "拆解需求", "先拆解再实现", "  单测全绿  ",
                                null, null, 0, 0, 0),
                        new WorkflowNodeCommand(secondId, 12L, "执行者", "实现与自检", "按拆解结果动手",
                                null, null, null, 1, 0, 0))));
        assertEquals(2, linked.templateVersion());

        WorkflowServiceImpl reopened = new WorkflowServiceImpl(new WorkflowRepositoryImpl(path), agentGate(11L, 12L));
        WorkflowVO loaded = reopened.findById(created.id());
        assertEquals(firstId, loaded.entryNodeId());
        assertEquals(List.of("拆解需求", "实现与自检"),
                loaded.nodes().stream().map(node -> node.title()).toList());
        assertEquals("单测全绿", loaded.nodes().get(0).acceptanceCriteria(),
                "验收标准随节点写进 workflows.json 并去空白，重开文件照样读得回来");
        assertNull(loaded.nodes().get(1).acceptanceCriteria(), "没填验收标准的节点读回空，不冒充填过");

        // 只改第二个节点的任务：模板版本递增，没动的第一节点版本原地不动
        WorkflowVO revised = reopened.update(created.id(), new WorkflowCommand("发布流水线", "说明", firstId,
                List.of(new WorkflowNodeCommand(firstId, 11L, "执行者", "拆解需求", "先拆解再实现", "  单测全绿  ",
                                null, null, 0, 0, 0),
                        node(secondId, 12L, "实现与自检", 1, "按拆解结果动手并自检"))));
        assertEquals(3, revised.templateVersion());
        assertEquals(1, revised.nodes().get(0).version());
        assertEquals(2, revised.nodes().get(1).version());

        ClientException dangling = assertThrows(ClientException.class, () -> reopened.update(created.id(),
                new WorkflowCommand("发布流水线", "说明", firstId, List.of(
                        new WorkflowNodeCommand(firstId, 11L, "执行者", "拆解需求", "后继指向不存在的节点",
                                null, 999L, null, 0, 0, 0)))));
        assertTrue(dangling.getMessage().contains("后继不在节点集合里"), dangling.getMessage());

        ClientException cycle = assertThrows(ClientException.class, () -> reopened.create(
                new WorkflowCommand("环", null, null, List.of(
                        new WorkflowNodeCommand(1L, 11L, null, "甲", "任务", null, 2L, null, 0, 0, 0),
                        new WorkflowNodeCommand(2L, 11L, null, "乙", "任务", null, 1L, null, 1, 0, 0)))));
        assertTrue(cycle.getMessage().contains("成环"), cycle.getMessage());

        // 失败分支允许跨节点回环（修复回跳），它不会被当成死循环拦下
        WorkflowVO looping = reopened.create(new WorkflowCommand("回环", null, null, List.of(
                new WorkflowNodeCommand(1L, 11L, null, "实现", "任务", null, null, 2L, 0, 0, 0),
                new WorkflowNodeCommand(2L, 11L, null, "修复", "任务", null, 1L, null, 1, 0, 0))));
        assertEquals(2, looping.nodes().size());

        ClientException missingAgent = assertThrows(ClientException.class, () -> reopened.create(
                new WorkflowCommand("没有执行者", null, null, List.of(
                        new WorkflowNodeCommand(null, 99L, null, "实现", "任务", null, null, null, 0, 0, 0)))));
        assertTrue(missingAgent.getMessage().contains("绑定的 Agent 不存在"), missingAgent.getMessage());

        reopened.delete(created.id());
        assertThrows(ClientException.class, () -> reopened.findById(created.id()));
    }

    @Test
    @DisplayName("运行实例 H2：启动即冻结节点，推进受状态约束，删除连坐清节点")
    void runSnapshotFreezesNodesAndCascadesDelete() {
        database = H2TestDatabase.create("agentflow");
        WorkflowRepositoryImpl templates = new WorkflowRepositoryImpl(directory.resolve("workflows.json").toString());
        SqlSessionFactory factory = database.sessionFactory(WorkflowRunMapper.class, WorkflowNodeRunMapper.class);

        try (SqlSession session = factory.openSession(true)) {
            WorkflowRunRepositoryImpl runRepository =
                    new WorkflowRunRepositoryImpl(session.getMapper(WorkflowRunMapper.class));
            WorkflowNodeRunRepositoryImpl nodeRunRepository =
                    new WorkflowNodeRunRepositoryImpl(session.getMapper(WorkflowNodeRunMapper.class));
            WorkflowServiceImpl templateService = new WorkflowServiceImpl(templates, agentGate(11L, 12L));
            WorkflowRunServiceImpl runService =
                    new WorkflowRunServiceImpl(templates, runRepository, nodeRunRepository, agentGate(11L, 12L));

            WorkflowVO template = templateService.create(new WorkflowCommand("发布流水线", null, null, List.of(
                    new WorkflowNodeCommand(null, 11L, "执行者", "拆解需求", "先拆解再实现", FROZEN_CRITERIA,
                            null, null, 0, 0, 0),
                    node(null, 12L, "实现与自检", 1, "按拆解结果动手"))));
            ClientException missingEntry = assertThrows(ClientException.class, () -> runService.create(
                    createCommand(template.id(), 700L)));
            assertTrue(missingEntry.getMessage().contains("入口节点"), missingEntry.getMessage());
            assertEquals(0, templateService.findById(template.id()).runCount(), "启动被拒不能累加运行次数");

            Long entryTemplateNodeId = template.nodes().get(0).id();
            Long secondTemplateNodeId = template.nodes().get(1).id();
            templateService.update(template.id(), new WorkflowCommand("发布流水线", null, entryTemplateNodeId,
                    List.of(new WorkflowNodeCommand(entryTemplateNodeId, 11L, "执行者", "拆解需求", "先拆解再实现",
                                    FROZEN_CRITERIA, null, null, 0, 0, 0),
                            node(secondTemplateNodeId, 12L, "实现与自检", 1, "按拆解结果动手"))));

            WorkflowRunVO run = runService.create(createCommand(template.id(), 700L));
            assertEquals("PREPARED", run.status());
            // 存盘后节点 Agent 被删：启动门禁拦住，不冻结一条注定跑不起来的运行
            WorkflowRunServiceImpl gateWithoutAgents =
                    new WorkflowRunServiceImpl(templates, runRepository, nodeRunRepository, agentGate());
            ClientException goneAgent = assertThrows(ClientException.class, () -> gateWithoutAgents.create(
                    createCommand(template.id(), 700L)));
            assertTrue(goneAgent.getMessage().contains("绑定的 Agent 不存在"), goneAgent.getMessage());
            assertEquals("发布流水线", run.workflowTitle());
            assertEquals(2, run.workflowVersion(), "模板改过一次，运行实例记的是当时那一版");
            assertEquals(700L, run.workspaceId());
            assertNull(run.sessionId(), "运行实例不再挂任何聊天会话");
            assertEquals(run.entryNodeId(), run.currentNodeId(), "启动后指针就落在入口节点上");
            assertEquals(requirement(), run.requirement(), "启动时填写的需求随运行冻结，可选项与附件一起留下");
            assertEquals(requirement(), runService.findRun(run.id()).requirement(),
                    "需求整份 JSON 落库，重新读回来的必须与填写的一致");
            assertEquals(1, templateService.findById(template.id()).runCount(), "启动一次就记一次运行次数");

            List<WorkflowNodeRunVO> nodeRuns = runService.listNodeRuns(run.id());
            assertEquals(List.of("拆解需求", "实现与自检"),
                    nodeRuns.stream().map(WorkflowNodeRunVO::title).toList());
            WorkflowNodeRunVO entry = nodeRuns.getFirst();
            assertEquals(run.entryNodeId(), entry.id());
            assertEquals(entryTemplateNodeId, entry.templateNodeId());
            assertEquals(FROZEN_CRITERIA, entry.acceptanceCriteria(),
                    "验收标准随冻结配置一起落库，运行期只读它");

            // 运行期改模板：已冻结的节点副本一个字都不动
            templateService.update(template.id(), new WorkflowCommand("改名后的流水线", null, entryTemplateNodeId,
                    List.of(new WorkflowNodeCommand(entryTemplateNodeId, 11L, "执行者", "拆解需求", "改过的任务",
                                    "改过的验收标准", null, null, 0, 0, 0),
                            node(secondTemplateNodeId, 12L, "实现与自检", 1, "按拆解结果动手"))));
            assertEquals("先拆解再实现", entry.task());
            assertEquals(FROZEN_CRITERIA, runService.listNodeRuns(run.id()).getFirst().acceptanceCriteria(),
                    "模板改了验收标准，已冻结的节点副本不能跟着变");

            WorkflowNodeRunVO running = runService.updateNodeRun(entry.id(),
                    new WorkflowNodeRunCommand("RUNNING", null, null, 0L, 0L, null));
            assertEquals(1, running.execCount());
            assertNotNull(running.startAt());
            WorkflowNodeRunVO bound = runService.bindNodeSubSession(entry.id(), 88001L);
            assertEquals(88001L, bound.subSessionId());
            assertEquals("RUNNING", bound.status(), "绑定子会话不能改变节点状态");
            assertEquals(1, bound.execCount(), "绑定子会话不能递增执行次数");
            assertEquals(88001L, runService.listNodeRuns(run.id()).getFirst().subSessionId(),
                    "绑定的 subSessionId 必须持久落库");
            WorkflowNodeRunVO succeeded = runService.updateNodeRun(entry.id(),
                    new WorkflowNodeRunCommand("SUCCEEDED", "拆解完成", null, 120L, 80L, 1500L));
            assertEquals(1500L, succeeded.durationMs(), "执行方给的实测耗时优先");
            assertEquals("拆解完成", succeeded.output());
            assertThrows(ClientException.class, () -> runService.updateNodeRun(entry.id(),
                    new WorkflowNodeRunCommand("FAILED", null, "收不回来了", 0L, 0L, null)));

            // 失败回环靠重新进入执行：次数累加，上一轮结论被新一轮覆盖
            WorkflowNodeRunVO reentered = runService.updateNodeRun(entry.id(),
                    new WorkflowNodeRunCommand("RUNNING", null, null, 0L, 0L, null));
            assertEquals(2, reentered.execCount());
            WorkflowNodeRunVO failedAgain = runService.updateNodeRun(entry.id(),
                    new WorkflowNodeRunCommand("FAILED", null, "自检未过", 0L, 0L, null));
            assertEquals("自检未过", failedAgain.errMsg());

            WorkflowRunVO progressing = runService.progress(run.id(),
                    new WorkflowRunProgressCommand("RUNNING", secondNodeRunId(nodeRuns), 120L, 80L));
            assertEquals("RUNNING", progressing.status());
            assertNotNull(progressing.startAt());
            WorkflowRunVO finished = runService.progress(run.id(),
                    new WorkflowRunProgressCommand("SUCCEEDED", null, 300L, 200L));
            assertEquals("SUCCEEDED", finished.status());
            assertNotNull(finished.durationMs());
            assertEquals(300L, finished.inputTokens());
            assertThrows(ClientException.class, () -> runService.progress(run.id(),
                    new WorkflowRunProgressCommand("RUNNING", null, 0L, 0L)), "终态之后不能再推进");

            assertEquals(1, runService.listRuns(700L, null, null).size(), "按目标工作区过滤");
            assertEquals(1, runService.listRuns(null, template.id(), null).size(), "按模板过滤");
            assertEquals(1, runService.listRuns(null, null, "SUCCEEDED").size(), "按状态过滤到刚收口的这条");
            assertEquals(1, runService.listRuns(null, null, null).size(), "条件全缺省即列最近运行");
            assertTrue(runService.listRuns(999L, null, null).isEmpty(), "别的工作区不该命中这条运行");

            runService.deleteRun(run.id());
            assertThrows(ClientException.class, () -> runService.findRun(run.id()));
            assertTrue(nodeRunRepository.findByRunId(run.id()).isEmpty(), "删运行实例必须连坐清掉节点实例");
        }
    }

    @Test
    @DisplayName("启动清扫：遗留未终态的运行与节点统一收口为 INTERRUPTED，重复清扫幂等")
    void startupSweepInterruptsUnfinishedRuns() {
        database = H2TestDatabase.create("agentflow");
        WorkflowRepositoryImpl templates = new WorkflowRepositoryImpl(directory.resolve("workflows.json").toString());
        SqlSessionFactory factory = database.sessionFactory(WorkflowRunMapper.class, WorkflowNodeRunMapper.class);

        try (SqlSession session = factory.openSession(true)) {
            WorkflowRunRepositoryImpl runRepository =
                    new WorkflowRunRepositoryImpl(session.getMapper(WorkflowRunMapper.class));
            WorkflowNodeRunRepositoryImpl nodeRunRepository =
                    new WorkflowNodeRunRepositoryImpl(session.getMapper(WorkflowNodeRunMapper.class));
            WorkflowServiceImpl templateService = new WorkflowServiceImpl(templates, agentGate(11L));
            WorkflowRunServiceImpl runService =
                    new WorkflowRunServiceImpl(templates, runRepository, nodeRunRepository, agentGate(11L));

            WorkflowVO template = templateService.create(new WorkflowCommand("发布流水线", null, null, List.of(
                    node(null, 11L, "实现与自检", 0, "按拆解结果动手"),
                    node(null, 11L, "失败补偿", 1, "未触发的分支"))));
            Long entryTemplateNodeId = template.nodes().getFirst().id();
            Long fallbackTemplateNodeId = template.nodes().get(1).id();
            templateService.update(template.id(), new WorkflowCommand("发布流水线", null, entryTemplateNodeId,
                    List.of(new WorkflowNodeCommand(entryTemplateNodeId, 11L, "执行者", "实现与自检",
                                    "按拆解结果动手", null, null, fallbackTemplateNodeId, 0, 0, 0),
                            node(fallbackTemplateNodeId, 11L, "失败补偿", 1, "未触发的分支"))));

            // 一条已成功收口的历史运行（第二个分支节点未走到，天然保留 PREPARED）
            WorkflowRunVO completedRun = runService.create(createCommand(template.id(), 700L));
            WorkflowNodeRunVO completedEntry = runService.listNodeRuns(completedRun.id()).getFirst();
            runService.updateNodeRun(completedEntry.id(), new WorkflowNodeRunCommand("RUNNING", null, null, 0L, 0L, null));
            runService.updateNodeRun(completedEntry.id(), new WorkflowNodeRunCommand("SUCCEEDED", "ok", null, 10L, 5L, 100L));
            runService.progress(completedRun.id(), new WorkflowRunProgressCommand("SUCCEEDED", null, 10L, 5L));

            WorkflowRunVO run = runService.create(createCommand(template.id(), 700L));
            WorkflowNodeRunVO entry = runService.listNodeRuns(run.id()).getFirst();
            runService.updateNodeRun(entry.id(), new WorkflowNodeRunCommand("RUNNING", null, null, 0L, 0L, null));
            runService.progress(run.id(), new WorkflowRunProgressCommand("RUNNING", entry.id(), 0L, 0L));

            assertEquals(1, runService.interruptUnfinished(), "遗留一条在跑的实例，清扫必须命中它");
            assertEquals("INTERRUPTED", runService.findRun(run.id()).status());
            WorkflowNodeRunVO interrupted = runService.listNodeRuns(run.id()).getFirst();
            assertEquals("INTERRUPTED", interrupted.status());
            assertNotNull(interrupted.endAt(), "收口要记结束时间，否则页面上还是一段没有尽头的耗时");

            WorkflowNodeRunVO untouchedFallback = runService.listNodeRuns(completedRun.id()).get(1);
            assertEquals("PREPARED", untouchedFallback.status(), "已结束历史运行里未触达的分支节点不能被误伤");
            assertNull(untouchedFallback.endAt());

            assertEquals(0, runService.interruptUnfinished(), "已收口过再扫一遍不该有命中");
            assertThrows(ClientException.class, () -> runService.progress(run.id(),
                    new WorkflowRunProgressCommand("RUNNING", null, 0L, 0L)), "扫成终态后不能再被推进");
        }
    }

    private Long secondNodeRunId(List<WorkflowNodeRunVO> nodeRuns) {
        return nodeRuns.get(1).id();
    }

    /** 一次运行的需求表单夹具：五项全填，用来验证整份 JSON 落库后原样读回。 */
    private static WorkflowRequirement requirement() {
        return new WorkflowRequirement("补齐登录审计", "登录模块", "审计日志与单测", "不引第三方库",
                List.of("docs/auth.md", "docs/login.png"));
    }

    private static WorkflowRunCreateCommand createCommand(long workflowId, long workspaceId) {
        return new WorkflowRunCreateCommand(workflowId, workspaceId, requirement());
    }

    /** 只认这几个 Agent 存在的门禁：没列出来的 id 就是已被删。 */
    private static WorkflowAgentGate agentGate(Long... existingIds) {
        AgentService agentService = mock(AgentService.class);
        List<AgentVO> agents = Arrays.stream(existingIds).map(id -> {
            AgentVO agent = new AgentVO();
            agent.setId(id);
            return agent;
        }).toList();
        when(agentService.queryIn(anyCollection())).thenReturn(Result.success(agents));
        return new WorkflowAgentGate(agentService);
    }
    private WorkflowNodeCommand node(Long id, long agentId, String title, int sortOrder, String task) {
        return new WorkflowNodeCommand(id, agentId, "执行者", title, task, null, null, null, sortOrder, 0, 0);
    }
}
