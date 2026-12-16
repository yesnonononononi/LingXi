package com.summit.dp.session;

import com.summit.dp.execution.application.service.ExecutionLocator;
import com.summit.dp.execution.domain.repository.ExecutionRepository;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.infrastructure.persistence.mapper.SessionMapper;
import com.summit.dp.session.infrastructure.persistence.po.SessionPO;
import com.summit.dp.session.infrastructure.persistence.repository.SessionRepositoryImpl;
import com.summit.dp.shared.support.H2TestDatabase;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;

import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * 真 H2 验证 {@code SessionSource.WORKFLOW} 的两条口径：
 * 1. 子会话（{@code root_session_id != 0}）与团队委派复用键彻底隔离，但保留在会话树与级联清理之内；
 * 2. 任何 {@code WORKFLOW} 行都不进主列表分页与计数 —— 工作流运行自己是一级实体，节点轨迹行的
 *    {@code root_session_id} 指向运行标识，历史遗留的空壳主会话同样被拦掉。
 */
class WorkflowNodeSubSessionH2Test {

    @Test
    void isolatesWorkflowNodeFromTeamReuseWhileKeepingTreeMembership() {
        try (H2TestDatabase database = H2TestDatabase.create("workflow-node-sub-session")) {
            SqlSessionTemplate sql = H2TestDatabase.sqlSession(database.sessionFactory(SessionMapper.class));
            SessionMapper mapper = sql.getMapper(SessionMapper.class);

            mapper.insert(SessionPO.builder().id(1L).name("主会话").rootSessionId(0L).source("USER").build());
            // 先插入同 Agent 的工作流节点子会话（source = WORKFLOW）
            mapper.insert(SessionPO.builder().id(2L).name("步骤一").rootSessionId(1L).agentId(9L)
                    .source("WORKFLOW").build());

            SessionRepositoryImpl repository = new SessionRepositoryImpl(mapper);

            assertTrue(repository.findByRootAndAgent(1L, 9L).isEmpty(),
                    "团队委派复用查询不得命中 WORKFLOW 子会话");

            // 即使 WORKFLOW 子会话的 id 更新（后续节点又跑了一轮），委派仍只命中 USER 子会话
            mapper.insert(SessionPO.builder().id(3L).name("团队同事").rootSessionId(1L).agentId(9L)
                    .source("USER").build());
            mapper.insert(SessionPO.builder().id(4L).name("步骤二").rootSessionId(1L).agentId(9L)
                    .source("WORKFLOW").build());

            Optional<Session> reused = repository.findByRootAndAgent(1L, 9L);
            assertTrue(reused.isPresent());
            assertEquals(3L, reused.get().getId(), "只应命中 USER 委派子会话，跳过更晚的 WORKFLOW 子会话");

            assertEquals(Set.of(1L, 2L, 3L, 4L), Set.copyOf(repository.resolveTreeIds(1L)),
                    "主会话删除树解析仍应包含 WORKFLOW 子会话，防止留下孤儿");
            assertEquals(4, mapper.selectSessionTree(1L).size(),
                    "会话树查询需包含 WORKFLOW 子会话以支撑画布节点过程直达");

            // 三种不进主列表的来源：历史工作流空壳主会话、定时审计会话、侧栏旁路会话
            mapper.insert(SessionPO.builder().id(8L).name("工作流空壳主会话").rootSessionId(0L)
                    .source("WORKFLOW").build());
            mapper.insert(SessionPO.builder().id(5L).name("定时审计").rootSessionId(0L).source("SCHEDULED").build());
            mapper.insert(SessionPO.builder().id(6L).name("侧栏旁路").rootSessionId(0L).source("SIDE").build());
            mapper.insert(SessionPO.builder().id(7L).name("普通会话").rootSessionId(0L).source("USER").build());

            assertEquals(Set.of(1L, 7L),
                    Set.copyOf(mapper.selectRootPage(0L, 0, 10).stream().map(SessionPO::getId).toList()),
                    "只有 USER 来源的根会话进主列表，WORKFLOW / SCHEDULED / SIDE 均被拦下");
            assertEquals(2L, mapper.countRoot(0L), "分页与计数必须同源，隐藏来源不计数");
        }
    }

    @Test
    void nodeTraceRowRoutesExecutionBackToRunId() {
        try (H2TestDatabase database = H2TestDatabase.create("workflow-node-trace-routing")) {
            SqlSessionTemplate sql = H2TestDatabase.sqlSession(database.sessionFactory(SessionMapper.class));
            SessionMapper mapper = sql.getMapper(SessionMapper.class);

            // 节点轨迹行：id 是子会话，root_session_id 是运行标识；库里没有任何 root_session_id = 0 的根行
            mapper.insert(SessionPO.builder().id(88001L).name("步骤一").rootSessionId(424242L)
                    .agentId(9L).source("WORKFLOW").build());

            ExecutionLocator locator = new ExecutionLocator(mock(ExecutionRepository.class),
                    new SessionRepositoryImpl(mapper));

            assertEquals(424242L, locator.resolveRootSessionId(88001L),
                    "审批决策与事件推送必须沿轨迹行回指运行标识，而不是某个聊天主会话");
            assertEquals(424242L, locator.resolveRootSessionIdOrNull(88001L));
            assertTrue(mapper.selectRootPage(0L, 0, 10).isEmpty(), "运行标识下不该出现任何主会话行");
        }
    }
}
