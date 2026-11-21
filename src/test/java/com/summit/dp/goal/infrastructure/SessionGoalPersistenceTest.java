package com.summit.dp.goal.infrastructure;

import com.summit.dp.goal.domain.model.GoalAcceptKind;
import com.summit.dp.goal.domain.model.GoalStatus;
import com.summit.dp.goal.domain.model.SessionGoal;
import com.summit.dp.goal.domain.repository.SessionGoalRepository;
import com.summit.dp.goal.infrastructure.persistence.mapper.SessionGoalMapper;
import com.summit.dp.goal.infrastructure.repository.SessionGoalRepositoryImpl;
import com.summit.dp.shared.support.H2TestDatabase;
import org.mybatis.spring.SqlSessionTemplate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 目标表的 PO 往返（真实 H2 + 生产建表脚本）。
 *
 * <p>重点是「达成后必须把上次失败原因清成 NULL」：默认更新策略会跳过 null 字段，
 * 旧原因会一直留在库里继续被注入给模型。</p>
 */
class SessionGoalPersistenceTest {

    private final H2TestDatabase database = H2TestDatabase.create("goal");
    private final SessionGoalRepository repository;

    SessionGoalPersistenceTest() {
        SqlSessionTemplate template = H2TestDatabase.sqlSession(
                database.sessionFactory(SessionGoalMapper.class));
        repository = new SessionGoalRepositoryImpl(template.getMapper(SessionGoalMapper.class));
    }

    @AfterEach
    void shutdown() {
        database.shutdown();
    }

    @Test
    @DisplayName("按会话写入后可读回；达成后 last_gap 必须落成 NULL")
    void achievedGoalClearsLastGapInDatabase() {
        SessionGoal goal = SessionGoal.create(100L, 9001L, "把测试补到全绿",
                GoalAcceptKind.COMMAND, "mvn -o test", Instant.now());
        repository.save(goal);

        SessionGoal saved = repository.findBySessionId(9001L).orElseThrow();
        assertEquals("mvn -o test", saved.getAcceptCommand());
        assertEquals(GoalStatus.ACTIVE, saved.getStatus());

        saved.recordFailure("编译失败：找不到符号 A");
        repository.updateById(saved);
        assertEquals("编译失败：找不到符号 A",
                repository.findBySessionId(9001L).orElseThrow().getLastGap());

        SessionGoal reloaded = repository.findBySessionId(9001L).orElseThrow();
        reloaded.recordAchieved();
        repository.updateById(reloaded);

        SessionGoal achieved = repository.findBySessionId(9001L).orElseThrow();
        assertEquals(GoalStatus.ACHIEVED, achieved.getStatus());
        assertNull(achieved.getLastGap(), "达成后必须把失败原因清成 NULL，否则会一直注入过期原因");
        assertEquals(1, achieved.getGoalRounds());
    }

    @Test
    @DisplayName("同一会话只能有一行：覆盖写走 updateById，不会长出第二行")
    void resettingsAGoalKeepsASingleRow() {
        repository.save(SessionGoal.create(100L, 9002L, "旧目标",
                GoalAcceptKind.MANUAL, null, Instant.now()));

        SessionGoal replaced = SessionGoal.create(100L, 9002L, "新目标",
                GoalAcceptKind.COMMAND, "mvn -o test", Instant.now());
        repository.updateById(replaced);

        SessionGoal current = repository.findBySessionId(9002L).orElseThrow();
        assertEquals("新目标", current.getGoalText());
        assertEquals(1, database.queryColumn("SELECT id FROM session_goal WHERE session_id = 9002").size());
        assertTrue(current.isActive());
    }
}
