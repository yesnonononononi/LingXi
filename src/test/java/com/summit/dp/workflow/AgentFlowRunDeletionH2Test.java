package com.summit.dp.workflow;

import com.fasterxml.jackson.databind.ObjectMapper;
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
import com.summit.dp.checklist.domain.repository.ChecklistRepository;
import com.summit.dp.execution.application.port.ExecutionCheckpointMaintenance;
import com.summit.dp.execution.application.port.FileRecordMaintenance;
import com.summit.dp.execution.application.service.ExecutionSessionCleanupService;
import com.summit.dp.execution.infrastructure.persistence.mapper.ExecutionMapper;
import com.summit.dp.execution.infrastructure.persistence.mapper.ExecutionResumeTaskMapper;
import com.summit.dp.execution.infrastructure.repository.ExecutionRepositoryImpl;
import com.summit.dp.execution.infrastructure.repository.ExecutionResumeTaskRepositoryImpl;
import com.summit.dp.session.application.port.SessionAttachmentStore;
import com.summit.dp.session.application.port.SessionDraftImageStore;
import com.summit.dp.session.application.port.SessionDraftStore;
import com.summit.dp.session.application.port.SessionImageCache;
import com.summit.dp.session.application.service.ModelContextService;
import com.summit.dp.session.application.service.SessionDataPurger;
import com.summit.dp.session.domain.repo.SessionTokenAuditRepository;
import com.summit.dp.session.infrastructure.persistence.mapper.SessionMapper;
import com.summit.dp.session.infrastructure.persistence.mapper.SessionMessageMapper;
import com.summit.dp.session.infrastructure.persistence.repository.SessionMessageRepositoryImpl;
import com.summit.dp.session.infrastructure.persistence.repository.SessionRepositoryImpl;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.support.H2TestDatabase;
import com.summit.dp.task.domain.repository.TaskRepository;
import com.summit.dp.toolcall.application.service.CardAvailabilityPolicy;
import com.summit.dp.toolcall.infrastructure.persistence.mapper.ToolCallMapper;
import com.summit.dp.toolcall.infrastructure.persistence.repository.ToolCallRepositoryImpl;
import com.summit.dp.turn.infrastructure.persistence.mapper.ChatTurnMapper;
import com.summit.dp.turn.infrastructure.persistence.repository.ChatTurnRepositoryImpl;
import com.summit.dp.workflow.application.agentflow.AgentFlowRunDeletionService;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 删工作流运行的真 H2 级联验证：终态运行一删，运行、节点副本与整条节点轨迹逐表零残留。
 *
 * <p>只压两件容易做错的事：未终态的运行不许删（调度线程还在写它），
 * 以及按运行标识收拢的轨迹会话必须把会话行连同它的轮次、消息、执行、工具调用一起带走。</p>
 */
class AgentFlowRunDeletionH2Test {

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
    @DisplayName("删终态运行：未终态先拒，收口后连节点轨迹逐表清空")
    void deletingRunCascadesToWholeNodeTrace() {
        database = H2TestDatabase.create("run-deletion");
        WorkflowRepositoryImpl templates = new WorkflowRepositoryImpl(directory.resolve("workflows.json").toString());
        SqlSessionFactory factory = database.sessionFactory(SessionMapper.class, SessionMessageMapper.class,
                ChatTurnMapper.class, ToolCallMapper.class, ExecutionMapper.class, ExecutionResumeTaskMapper.class,
                WorkflowRunMapper.class, WorkflowNodeRunMapper.class);

        try (SqlSession sql = factory.openSession(true)) {
            SessionMapper sessionMapper = sql.getMapper(SessionMapper.class);
            SessionRepositoryImpl sessions = new SessionRepositoryImpl(sessionMapper);
            ExecutionRepositoryImpl executionRepository =
                    new ExecutionRepositoryImpl(sql.getMapper(ExecutionMapper.class));
            SessionDataPurger purger = new SessionDataPurger(
                    new SessionMessageRepositoryImpl(sql.getMapper(SessionMessageMapper.class), sessionMapper),
                    new ChatTurnRepositoryImpl(sql.getMapper(ChatTurnMapper.class)),
                    mock(TaskRepository.class),
                    mock(ChecklistRepository.class),
                    mock(SessionTokenAuditRepository.class),
                    new ToolCallRepositoryImpl(sql.getMapper(ToolCallMapper.class), new ObjectMapper(),
                            mock(CardAvailabilityPolicy.class)),
                    new ExecutionSessionCleanupService(executionRepository,
                            new ExecutionResumeTaskRepositoryImpl(sql.getMapper(ExecutionResumeTaskMapper.class)),
                            mock(ExecutionCheckpointMaintenance.class),
                            mock(FileRecordMaintenance.class)),
                    mock(ModelContextService.class),
                    mock(SessionImageCache.class),
                    mock(SessionDraftStore.class),
                    mock(SessionDraftImageStore.class),
                    mock(SessionAttachmentStore.class));

            WorkflowServiceImpl templateService = new WorkflowServiceImpl(templates, agentGate());
            WorkflowRunServiceImpl runService = new WorkflowRunServiceImpl(templates,
                    new WorkflowRunRepositoryImpl(sql.getMapper(WorkflowRunMapper.class)),
                    new WorkflowNodeRunRepositoryImpl(sql.getMapper(WorkflowNodeRunMapper.class)),
                    agentGate());
            AgentFlowRunDeletionService deletion = new AgentFlowRunDeletionService(runService, sessions, purger);

            WorkflowVO template = templateService.create(new WorkflowCommand("发布流水线", null, null,
                    List.of(node(null, 11L, "拆解需求", 0, "先拆解再实现"))));
            Long entryTemplateNodeId = template.nodes().getFirst().id();
            templateService.update(template.id(), new WorkflowCommand("发布流水线", null, entryTemplateNodeId,
                    List.of(node(entryTemplateNodeId, 11L, "拆解需求", 0, "先拆解再实现"))));

            WorkflowRunVO run = runService.create(new WorkflowRunCreateCommand(template.id(), 7L,
                    new WorkflowRequirement("拆解需求", null, null, null, null)));
            WorkflowNodeRunVO entry = runService.listNodeRuns(run.id()).getFirst();
            runService.updateNodeRun(entry.id(), new WorkflowNodeRunCommand("RUNNING", null, null, 0L, 0L, null));
            // 节点轨迹行挂在运行标识下：root_session_id = run.id，没有对应的聊天主会话行
            long subSessionId = 88001L;
            runService.bindNodeSubSession(entry.id(), subSessionId);
            database.execute("INSERT INTO session (id, name, root_session_id, source)"
                    + " VALUES (" + subSessionId + ", '步骤一', " + run.id() + ", 'WORKFLOW')");
            database.execute("INSERT INTO chat_turn (id, session_id, status) VALUES (7001, " + subSessionId
                    + ", 'COMPLETED')");
            database.execute("INSERT INTO session_message (id, session_id, type, content) VALUES (8001, "
                    + subSessionId + ", 'USER', '拆解需求')");
            database.execute("INSERT INTO execution (id, session_id, status) VALUES (9001, " + subSessionId + ", 2)");
            database.execute("INSERT INTO tool_call (id, conversation_id, execution_id, tool_name, type, status)"
                    + " VALUES ('tc-1', " + subSessionId + ", 9001, 'command', 'TOOL', 'COMPLETED')");

            ClientException rejected = assertThrows(ClientException.class, () -> deletion.delete(run.id()));
            assertTrue(rejected.getMessage().contains("请先停止"), rejected.getMessage());
            assertEquals("1", database.queryString("SELECT COUNT(1) FROM workflow_runtime"),
                    "拒绝删除后运行必须还在");
            assertEquals("1", database.queryString("SELECT COUNT(1) FROM session WHERE id = " + subSessionId),
                    "拒绝删除后节点轨迹必须还在");

            runService.updateNodeRun(entry.id(),
                    new WorkflowNodeRunCommand("SUCCEEDED", "拆解完成", null, 120L, 80L, 1500L));
            runService.progress(run.id(), new WorkflowRunProgressCommand("SUCCEEDED", null, 120L, 80L));

            deletion.delete(run.id());

            for (String table : List.of("workflow_runtime", "workflow_node_runtime", "session",
                    "chat_turn", "session_message", "execution", "tool_call")) {
                assertEquals("0", database.queryString("SELECT COUNT(1) FROM " + table), "表应已清空: " + table);
            }
        }
    }

    /** 只认这几个 Agent 存在的门禁：没列出的 id 就是已被删。 */
    private static WorkflowAgentGate agentGate() {
        AgentService agentService = mock(AgentService.class);
        List<AgentVO> agents = Arrays.stream(new Long[]{11L}).map(id -> {
            AgentVO agent = new AgentVO();
            agent.setId(id);
            return agent;
        }).toList();
        when(agentService.queryIn(anyCollection())).thenReturn(Result.success(agents));
        return new WorkflowAgentGate(agentService);
    }

    private static WorkflowNodeCommand node(Long id, long agentId, String title, int sortOrder, String task) {
        return new WorkflowNodeCommand(id, agentId, "执行者", title, task, null, null, null, sortOrder, 0, 0);
    }
}
