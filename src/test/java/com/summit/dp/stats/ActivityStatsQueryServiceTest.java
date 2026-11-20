package com.summit.dp.stats;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.shared.support.H2TestDatabase;
import com.summit.dp.stats.application.service.impl.ActivityStatsQueryServiceImpl;
import com.summit.dp.stats.application.vo.DailyActivityPointVO;
import com.summit.dp.stats.application.vo.DailyActivityVO;
import com.summit.dp.stats.infrastructure.persistence.mapper.DailyActivityStatMapper;
import com.summit.dp.stats.infrastructure.repository.ActivityStatsRepositoryImpl;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 活动热力图的按天聚合：验证时区切天、范围边界与稀疏输出。
 *
 * <p>这几条用例的价值不在「跑通」，而在时区偏移一旦被写回 0 或符号写反就必须变红——
 * 库里存的是 UTC 墙钟，偏移算错不会报错，只会安静地把每天的活动挪到前一天或后一天。</p>
 */
class ActivityStatsQueryServiceTest {

    private final List<H2TestDatabase> databases = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        for (H2TestDatabase database : databases) {
            database.shutdown();
        }
        databases.clear();
    }

    @Test
    @DisplayName("东八区凌晨的活动归到本地当天，不归 UTC 前一天")
    void localMidnightBelongsToLocalDay() {
        H2TestDatabase database = newDatabase("stats-tz");
        // UTC 2026-01-03 17:30 = 东八区 2026-01-04 01:30
        insertUserMessage(database, 1L, "2026-01-03 17:30:00");

        DailyActivityVO east8 = query(database, 2026, 480);
        assertEquals(1, east8.days().size(), "东八区口径应只有一天有活动");
        assertEquals("2026-01-04", east8.days().get(0).day(),
                "UTC 17:30 在东八区已是次日凌晨，必须归到 2026-01-04；"
                        + "归到 01-03 说明偏移没带进 SQL 的分组表达式");

        DailyActivityVO utc = query(database, 2026, 0);
        assertEquals("2026-01-03", utc.days().get(0).day(), "零偏移口径下同一条消息应落在 UTC 当天");
    }

    @Test
    @DisplayName("时区偏移决定年边界归属：UTC 年末在东八区已跨到下一年")
    void yearBoundaryFollowsLocalZone() {
        H2TestDatabase database = newDatabase("stats-year");
        // UTC 2025-12-31 16:30 = 东八区 2026-01-01 00:30
        insertUserMessage(database, 2L, "2025-12-31 16:30:00");

        DailyActivityVO east8 = query(database, 2026, 480);
        assertEquals(1L, east8.total(), "东八区口径下这条消息属于 2026 年，查询 2026 必须包含它");
        assertEquals("2026-01-01", east8.days().get(0).day());

        DailyActivityVO utc = query(database, 2026, 0);
        assertEquals(0L, utc.total(), "零偏移口径下它属于 2025 年，查 2026 不该出现");
    }

    @Test
    @DisplayName("只返回有活动的天，且合计与单日峰值由同一批数据算出")
    void sparseDaysWithTotalAndMax() {
        H2TestDatabase database = newDatabase("stats-sparse");
        insertUserMessage(database, 11L, "2026-03-02 02:00:00");
        insertUserMessage(database, 12L, "2026-03-02 03:00:00");
        insertUserMessage(database, 13L, "2026-03-02 04:00:00");
        insertUserMessage(database, 14L, "2026-03-05 01:00:00");
        // 非 USER 消息不计入口径：AI/TOOL 行数随回答分段与工具链放大，不代表使用频次
        insertMessage(database, 15L, "AI", "2026-03-02 05:00:00");
        insertMessage(database, 16L, "TOOL", "2026-03-02 06:00:00");

        DailyActivityVO vo = query(database, 2026, 480);

        assertEquals(2, vo.days().size(), "只有 03-02 与 03-05 两条有活动的天，不能给整年补零");
        assertEquals("2026-03-02", vo.days().get(0).day());
        assertEquals(3L, vo.days().get(0).count(), "AI/TOOL 行不得计入用户提问口径");
        assertEquals(4L, vo.total());
        assertEquals(3L, vo.maxCount(), "峰值必须与实际最大单日计数一致");
        assertEquals("user_message", vo.metric());
        assertEquals(480, vo.tzOffsetMinutes());
    }

    @Test
    @DisplayName("V24 迁移脚本真的建出了覆盖索引")
    void activityIndexExists() {
        H2TestDatabase database = newDatabase("stats-index");
        String count = database.queryString("SELECT CAST(COUNT(1) AS VARCHAR) FROM INFORMATION_SCHEMA.INDEXES"
                + " WHERE INDEX_NAME = 'IDX_SESSION_MSG_TYPE_TIME'");
        assertEquals("1", count, "缺少 (type, create_time) 索引时跨年聚合会退化为全表扫描");
    }

    @Test
    @DisplayName("无活动的一年返回空 days，不伪造零值数据")
    void emptyYearReturnsNoDays() {
        H2TestDatabase database = newDatabase("stats-empty");
        DailyActivityVO vo = query(database, 2026, 480);
        assertTrue(vo.days().isEmpty(), "没有任何消息时 days 必须为空");
        assertEquals(0L, vo.total());
        assertEquals(0L, vo.maxCount());
        assertFalse(vo.days().stream().anyMatch((DailyActivityPointVO point) -> point.count() == 0L),
                "空年不得混入零值格子：前端要靠「无实例」区分「没活动」与「没数据」");
    }

    private DailyActivityVO query(H2TestDatabase database, int year, int tzOffsetMinutes) {
        SqlSessionFactory factory = database.sessionFactory(DailyActivityStatMapper.class);
        SqlSessionTemplate template = H2TestDatabase.sqlSession(factory);
        DailyActivityStatMapper mapper = template.getMapper(DailyActivityStatMapper.class);
        ActivityStatsQueryServiceImpl service =
                new ActivityStatsQueryServiceImpl(new ActivityStatsRepositoryImpl(mapper));
        Result<DailyActivityVO> result = service.dailyActivity(year, "user_message", tzOffsetMinutes);
        return result.getData();
    }

    private void insertUserMessage(H2TestDatabase database, long id, String utcWallClock) {
        insertMessage(database, id, "USER", utcWallClock);
    }

    private void insertMessage(H2TestDatabase database, long id, String type, String utcWallClock) {
        database.execute("INSERT INTO session_message (id, session_id, type, content, create_time)"
                + " VALUES (" + id + ", 1, '" + type + "', 'probe', TIMESTAMP '" + utcWallClock + "')");
    }

    private H2TestDatabase newDatabase(String prefix) {
        H2TestDatabase database = H2TestDatabase.create(prefix);
        databases.add(database);
        return database;
    }
}
