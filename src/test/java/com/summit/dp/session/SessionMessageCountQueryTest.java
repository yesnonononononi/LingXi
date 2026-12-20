package com.summit.dp.session;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.dp.session.infrastructure.persistence.mapper.SessionMapper;
import com.summit.dp.session.infrastructure.persistence.mapper.SessionMessageMapper;
import com.summit.dp.session.infrastructure.persistence.po.SessionMessagePO;
import com.summit.dp.session.infrastructure.persistence.repository.SessionMessageRepositoryImpl;
import com.summit.dp.shared.support.H2TestDatabase;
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
 * 批量消息条数查询：一次分组计数取回整批映射。
 *
 * <p>落真实 H2 是因为这条 SQL 原先走 {@code selectMaps} 拿列名当键，H2 回传的大写列名对不上，
 * 结果永远是空映射、会话树里每条消息数都显示 0 —— mock 验不出这种「静默丢行」。</p>
 */
class SessionMessageCountQueryTest {

    private H2TestDatabase database;
    private SessionMessageMapper messageMapper;
    private SessionMessageRepositoryImpl repository;

    @BeforeEach
    void setup() {
        database = H2TestDatabase.create("SessionMessageCountQueryTest");
        SqlSessionTemplate sql = H2TestDatabase.sqlSession(
                database.sessionFactory(SessionMapper.class, SessionMessageMapper.class));
        messageMapper = sql.getMapper(SessionMessageMapper.class);
        repository = new SessionMessageRepositoryImpl(messageMapper, sql.getMapper(SessionMapper.class),
                new ObjectMapper());
    }

    @AfterEach
    void shutdown() {
        database.shutdown();
    }

    @Test
    @DisplayName("一次查询给出各会话消息条数：没有消息的会话不进映射")
    void countsEachSessionInOneQuery() {
        insertMessage(1L, 21L);
        insertMessage(2L, 21L);
        insertMessage(3L, 22L);

        Map<Long, Long> counts = repository.countBySessionIds(List.of(21L, 22L, 23L));

        assertEquals(2L, counts.get(21L));
        assertEquals(1L, counts.get(22L));
        assertEquals(0L, counts.getOrDefault(23L, 0L), "没有消息的会话按 0 计");
        assertEquals(2, counts.size(), "只返回有消息的会话");
    }

    @Test
    @DisplayName("空入参直接给空映射，不拼出非法的 IN ()")
    void emptyInputSendsNoQuery() {
        assertTrue(repository.countBySessionIds(List.of()).isEmpty());
    }

    /** 只写必填列：测试只关心 {@code session_id} 的分组结果。 */
    private void insertMessage(long id, long sessionId) {
        messageMapper.insert(SessionMessagePO.builder().id(id).sessionId(sessionId)
                .type("USER").content("消息 " + id).createTime(Instant.parse("2026-10-01T00:00:00Z")).build());
    }
}
