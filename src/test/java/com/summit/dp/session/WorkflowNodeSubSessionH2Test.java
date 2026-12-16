package com.summit.dp.session;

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

/**
 * 真 H2 验证工作流节点子会话（{@code WORKFLOW_NODE}）：
 * 既与团队委派复用键（{@code root_session_id, agent_id}）彻底隔离，又保留在会话树与删会话级联清理之内。
 */
class WorkflowNodeSubSessionH2Test {

    @Test
    void isolatesWorkflowNodeFromTeamReuseWhileKeepingTreeMembership() {
        try (H2TestDatabase database = H2TestDatabase.create("workflow-node-sub-session")) {
            SqlSessionTemplate sql = H2TestDatabase.sqlSession(database.sessionFactory(SessionMapper.class));
            SessionMapper mapper = sql.getMapper(SessionMapper.class);

            mapper.insert(SessionPO.builder().id(1L).name("主会话").rootSessionId(0L).source("USER").build());
            // 先插入同 Agent 的工作流节点子会话
            mapper.insert(SessionPO.builder().id(2L).name("步骤一").rootSessionId(1L).agentId(9L)
                    .source("WORKFLOW_NODE").build());

            SessionRepositoryImpl repository = new SessionRepositoryImpl(mapper);

            assertTrue(repository.findByRootAndAgent(1L, 9L).isEmpty(),
                    "团队委派复用查询不得命中 WORKFLOW_NODE 子会话");

            // 即使 WORKFLOW_NODE 的 id 更新（后续节点又跑了一轮），委派仍只命中 USER 子会话
            mapper.insert(SessionPO.builder().id(3L).name("团队同事").rootSessionId(1L).agentId(9L)
                    .source("USER").build());
            mapper.insert(SessionPO.builder().id(4L).name("步骤二").rootSessionId(1L).agentId(9L)
                    .source("WORKFLOW_NODE").build());

            Optional<Session> reused = repository.findByRootAndAgent(1L, 9L);
            assertTrue(reused.isPresent());
            assertEquals(3L, reused.get().getId(), "只应命中 USER 委派子会话，跳过更晚的 WORKFLOW_NODE");

            assertEquals(Set.of(1L, 2L, 3L, 4L), Set.copyOf(repository.resolveTreeIds(1L)),
                    "主会话删除树解析仍应包含 WORKFLOW_NODE 子会话，防止留下孤儿");
            assertEquals(4, mapper.selectSessionTree(1L).size(),
                    "会话树查询需包含 WORKFLOW_NODE 以支撑画布节点过程直达");
            assertEquals(1, mapper.selectRootPage(0L, 0, 10).size(),
                    "主会话分页只应包含主会话，不能包含 WORKFLOW_NODE");
            assertEquals(1L, mapper.countRoot(0L));
        }
    }
}
