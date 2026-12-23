package com.summit.lx.session;

import com.summit.lx.session.infrastructure.persistence.mapper.SessionMapper;
import com.summit.lx.session.infrastructure.persistence.po.SessionPO;
import com.summit.lx.session.infrastructure.persistence.repository.SessionRepositoryImpl;
import com.summit.lx.shared.support.H2TestDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 智能体执行体引用计数：批量删除前的判定要一次拿全批映射。
 *
 * <p>落在真实 H2 上验的是 SQL 与映射本身 —— 分组查询的列名与聚合结果只有库里才跑得出来，
 * 换成 mock 就只能验「方法被调过一次」，验不出计数串行或列映射失效。</p>
 */
class SessionExecutorAgentRefCountTest {

    private H2TestDatabase database;
    private SessionMapper mapper;
    private SessionRepositoryImpl repository;

    @BeforeEach
    void setup() {
        database = H2TestDatabase.create("SessionExecutorAgentRefCountTest");
        SqlSessionTemplate sql = H2TestDatabase.sqlSession(database.sessionFactory(SessionMapper.class));
        mapper = sql.getMapper(SessionMapper.class);
        repository = new SessionRepositoryImpl(mapper);
    }

    @AfterEach
    void shutdown() {
        database.shutdown();
    }

    @Test
    @DisplayName("一次查询给出各智能体的引用数：未被引用的不进映射，未绑定执行体的会话不计")
    void countsEachAgentInOneQuery() {
        insertSession(1L, 7L);
        insertSession(2L, 7L);
        insertSession(3L, 9L);
        insertSession(4L, null);

        Map<Long, Long> counts = repository.countByExecutorAgents(List.of(7L, 9L, 11L));

        assertEquals(2L, counts.get(7L));
        assertEquals(1L, counts.get(9L));
        assertEquals(0L, counts.getOrDefault(11L, 0L), "没有会话引用的智能体按 0 计");
        assertEquals(2, counts.size(), "只返回有引用的智能体");
    }

    @Test
    @DisplayName("空入参直接给空映射，不拼出非法的 IN ()")
    void emptyInputSendsNoQuery() {
        assertTrue(repository.countByExecutorAgents(List.of()).isEmpty());
    }

    /** 只写必填列：测试只关心 {@code executor_agent_id} 这一列的引用关系。 */
    private void insertSession(long id, Long executorAgentId) {
        Instant createdAt = Instant.parse("2026-10-01T00:00:00Z");
        mapper.insert(SessionPO.builder().id(id).name("引用计数测试").rootSessionId(0L)
                .executorAgentId(executorAgentId)
                .createTime(createdAt).lastActivityTime(createdAt).build());
    }
}
