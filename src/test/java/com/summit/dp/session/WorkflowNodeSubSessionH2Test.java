package com.summit.dp.session;

import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.model.SessionSource;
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
 * 真 H2 验证统一后的 {@code SessionSource.WORKFLOW}：
 * 1. 子会话（{@code root_session_id != 0}）与团队委派复用键彻底隔离，但保留在会话树与级联清理之内；
 * 2. 主会话（{@code root_session_id = 0}）经 {@link SessionRepositoryImpl#markWorkflowSource}
 *    可从 {@code USER} 幂等升级为 {@code WORKFLOW}，照常进主列表分页，且不误覆写 {@code SCHEDULED}/{@code SIDE}。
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

            // 主会话由 USER 升级为 WORKFLOW，仍保留在主会话分页与计数里
            repository.markWorkflowSource(1L);
            assertEquals(SessionSource.WORKFLOW, repository.findById(1L).orElseThrow().getSource());
            assertEquals(1, mapper.selectRootPage(0L, 0, 10).size(),
                    "WORKFLOW 主会话必须保留在主列表里，节点子会话不进主列表");
            assertEquals(1L, mapper.countRoot(0L));

            // 特殊来源（SCHEDULED / SIDE）与普通 USER 子会话不被 markWorkflowSource 误改写
            mapper.insert(SessionPO.builder().id(5L).name("定时审计").rootSessionId(0L).source("SCHEDULED").build());
            mapper.insert(SessionPO.builder().id(6L).name("侧栏旁路").rootSessionId(0L).source("SIDE").build());
            repository.markWorkflowSource(5L);
            repository.markWorkflowSource(6L);
            repository.markWorkflowSource(3L);
            assertEquals(SessionSource.SCHEDULED, repository.findById(5L).orElseThrow().getSource());
            assertEquals(SessionSource.SIDE, repository.findById(6L).orElseThrow().getSource());
            assertEquals(SessionSource.USER, repository.findById(3L).orElseThrow().getSource());
        }
    }
}
