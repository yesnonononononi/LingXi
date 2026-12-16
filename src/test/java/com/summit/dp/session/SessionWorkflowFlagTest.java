package com.summit.dp.session;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.summit.dp.agent.domain.repository.AgentRepository;
import com.summit.dp.agentflow.application.service.WorkflowRunService;
import com.summit.dp.execution.application.service.impl.ExecutionQueryServiceImpl;
import com.summit.dp.execution.infrastructure.persistence.mapper.ExecutionMapper;
import com.summit.dp.execution.infrastructure.repository.ExecutionRepositoryImpl;
import com.summit.dp.session.application.service.SessionAggregateService;
import com.summit.dp.session.application.service.SessionMessageQueryService;
import com.summit.dp.session.application.service.TurnViewService;
import com.summit.dp.session.application.service.impl.SessionServiceImpl;
import com.summit.dp.session.infrastructure.persistence.mapper.SessionMapper;
import com.summit.dp.session.infrastructure.persistence.po.SessionPO;
import com.summit.dp.session.infrastructure.persistence.repository.SessionRepositoryImpl;
import com.summit.dp.shared.persistence.MyBatisTypeHandlers;
import com.summit.dp.shared.support.H2TestDatabase;
import com.summit.dp.shared.vo.SessionVO;
import com.summit.dp.team.application.service.TeamService;
import com.summit.dp.turn.application.convert.ChatTurnConverter;
import com.summit.dp.turn.application.service.ChatTurnService;
import com.summit.dp.workspace.application.service.WorkspaceService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.context.ApplicationEventPublisher;

import java.util.Collection;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 验证 {@link SessionServiceImpl} 会批量反查并填充 {@code SessionVO#isHasWorkflowRuns()}，
 * 供前端将工作区下触发过工作流的主会话收敛进「工作流」二级文件夹。
 */
class SessionWorkflowFlagTest {

    private H2TestDatabase database;
    private SessionMapper sessions;
    private WorkflowRunService workflowRuns;
    private SessionServiceImpl service;

    @BeforeEach
    void setup() throws Exception {
        database = H2TestDatabase.create("SessionWorkflowFlagTest");
        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        MyBatisTypeHandlers.registerAll(configuration);
        configuration.addMapper(SessionMapper.class);
        configuration.addMapper(ExecutionMapper.class);
        MybatisSqlSessionFactoryBean factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(database);
        factory.setConfiguration(configuration);
        SqlSessionTemplate sql = H2TestDatabase.sqlSession(factory.getObject());
        sessions = sql.getMapper(SessionMapper.class);
        ExecutionMapper executions = sql.getMapper(ExecutionMapper.class);
        SessionRepositoryImpl repository = new SessionRepositoryImpl(sessions);
        SessionAggregateService aggregate = new SessionAggregateService(repository, null, null, null, null,
                mock(ApplicationEventPublisher.class));
        workflowRuns = mock(WorkflowRunService.class);
        service = new SessionServiceImpl(aggregate, mock(WorkspaceService.class), repository,
                mock(SessionMessageQueryService.class),
                new ExecutionQueryServiceImpl(new ExecutionRepositoryImpl(executions)),
                mock(TeamService.class), mock(AgentRepository.class), mock(ChatTurnService.class),
                new ChatTurnConverter(), mock(TurnViewService.class), workflowRuns);
    }

    @AfterEach
    void shutdown() {
        database.shutdown();
    }

    @Test
    @DisplayName("list 与 findById 按工作流运行存在性填充 hasWorkflowRuns，且子会话始终为 false")
    void populatesHasWorkflowRunsForRootSessions() {
        sessions.insert(SessionPO.builder().id(10L).name("工作流会话").rootSessionId(0L).source("USER").build());
        sessions.insert(SessionPO.builder().id(20L).name("普通会话").rootSessionId(0L).source("USER").build());
        sessions.insert(SessionPO.builder().id(30L).name("子节点").rootSessionId(10L).agentId(9L)
                .source("WORKFLOW_NODE").build());

        when(workflowRuns.findSessionIdsWithRuns(anyCollection())).thenReturn(Set.of(10L, 30L));

        Collection<SessionVO> page = service.list(1, 10).getData().getRecords();
        SessionVO workflowSession = page.stream().filter(s -> s.getId().equals(10L)).findFirst().orElseThrow();
        SessionVO regularSession = page.stream().filter(s -> s.getId().equals(20L)).findFirst().orElseThrow();

        assertTrue(workflowSession.isHasWorkflowRuns(), "触发过工作流的主会话必须标为 true");
        assertFalse(regularSession.isHasWorkflowRuns(), "普通主会话应为 false");

        assertTrue(service.findById(10L).getData().isHasWorkflowRuns());
        assertFalse(service.findById(20L).getData().isHasWorkflowRuns());
        assertFalse(service.findById(30L).getData().isHasWorkflowRuns(), "子会话不独立参与工作流分流");
    }
}
