package com.summit.dp.session;

import com.summit.dp.session.infrastructure.persistence.mapper.SessionMapper;
import com.summit.dp.session.infrastructure.persistence.po.SessionPO;
import com.summit.dp.session.infrastructure.persistence.repository.SessionRepositoryImpl;
import com.summit.dp.shared.support.H2TestDatabase;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 真 H2 验证删除级联的树解析要把侧栏会话算进来。
 *
 * <p><b>为什么必须真库</b>：侧栏会话 {@code root_session_id = 0}，不在任何会话树里，
 * 只能靠 {@code side_source_session_id} 反查并入。这条判据一旦漏掉，删来源会话后侧栏会话
 * 既进不了列表也没有入口，变成永远打不开、也删不掉的孤儿 —— 而且没有任何报错提示。</p>
 */
class SideChatSessionTreeH2Test {

    @Test
    void treeResolutionIncludesSideChatSessionsAttachedToAnyNode() {
        try (H2TestDatabase database = H2TestDatabase.create("side-chat-tree")) {
            SqlSessionTemplate sql = H2TestDatabase.sqlSession(database.sessionFactory(SessionMapper.class));
            SessionMapper mapper = sql.getMapper(SessionMapper.class);

            mapper.insert(SessionPO.builder().id(1L).name("主会话").rootSessionId(0L).source("USER").build());
            mapper.insert(SessionPO.builder().id(2L).name("子会话").rootSessionId(1L).agentId(9L)
                    .source("USER").build());
            // 侧栏挂主会话
            mapper.insert(SessionPO.builder().id(3L).name("主会话 · 旁路").rootSessionId(0L)
                    .source("SIDE").sideSourceSessionId(1L).build());
            // 侧栏挂子会话：树里必须按整棵树的 id 集合反查，不能只查根
            mapper.insert(SessionPO.builder().id(4L).name("子会话 · 旁路").rootSessionId(0L)
                    .source("SIDE").sideSourceSessionId(2L).build());

            SessionRepositoryImpl repository = new SessionRepositoryImpl(mapper);

            assertEquals(Set.of(1L, 2L, 3L, 4L), Set.copyOf(repository.resolveTreeIds(1L)),
                    "删根会话要连带删掉挂在根与子会话上的全部侧栏");
            assertEquals(Set.of(3L), Set.copyOf(repository.resolveTreeIds(3L)),
                    "直接删侧栏会话时只删它自己");
        }
    }
}
