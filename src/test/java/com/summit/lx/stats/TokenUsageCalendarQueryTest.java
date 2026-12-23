package com.summit.lx.stats;

import com.summit.lx.shared.support.H2TestDatabase;
import com.summit.lx.stats.application.query.TokenUsageStatsQuery;
import com.summit.lx.stats.application.service.impl.TokenUsageStatsServiceImpl;
import com.summit.lx.stats.application.vo.DailyTokenUsagePointVO;
import com.summit.lx.stats.application.vo.DailyTokenUsageVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 热力图数据源（{@code token_usage_ledger}）的按天聚合。
 *
 * <p>这几条用例守的是三件「错了不会报错、只会安静错」的事：</p>
 * <ol>
 *   <li><b>同一天的多轮要合计而不是取最大</b>：{@code MAX} 和 {@code SUM} 在单轮 fixtures
 *       下结果相同，只有一天多轮时才分得开；</li>
 *   <li><b>零用量的轮次不点亮格子</b>：账本里确实存在「这轮发生过但没采集到用量」的行；</li>
 *   <li><b>窗口是今年、且读的是账本不是 {@code chat_turn}</b>：把数据源换回去、或者让窗口
 *       变成滑动 12 个月，这两件事都不会抛异常，只会让图上少几格或多几格。</li>
 * </ol>
 */
class TokenUsageCalendarQueryTest {

    /** 窗口口径取本机时区，与生产一致（结算时也是按它切天）。 */
    private static final ZoneId ZONE = ZoneId.systemDefault();

    private final List<H2TestDatabase> databases = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        for (H2TestDatabase database : databases) {
            database.shutdown();
        }
        databases.clear();
    }

    @Test
    @DisplayName("同一天多轮取合计，不是单轮最大值")
    void sameDayTurnsAreSummed() {
        H2TestDatabase database = newDatabase("token-calendar-sum");
        // 同一天三轮：160 + 240 + 90 = 490。若误用 MAX，会得到 240。
        insertLedger(database, 1L, thisYearDay(10), 160L);
        insertLedger(database, 2L, thisYearDay(10), 240L);
        insertLedger(database, 3L, thisYearDay(10), 90L);
        insertLedger(database, 4L, thisYearDay(20), 700L);

        DailyTokenUsageVO vo = query(database);

        assertEquals(2, vo.days().size(), "只有两天有用量，不能补零成整年");
        assertEquals(thisYearDay(10), vo.days().get(0).day(), "按日期升序返回");
        assertEquals(490L, vo.days().get(0).tokens(), "同一天必须合计：MAX 会得到 240");
        assertEquals(700L, vo.maxDailyTokens(), "峰值取单日合计的最大值");
        assertEquals(1190L, vo.totalTokens());
    }

    @Test
    @DisplayName("零用量的轮次不点亮格子：否则连续天数与热力图都是假的")
    void zeroUsageTurnDoesNotLightUpTheDay() {
        H2TestDatabase database = newDatabase("token-calendar-zero");
        insertLedger(database, 1L, thisYearDay(5), 300L);
        // 未采集到用量的一轮：账本行确实存在（它发生过），但 total 是 0。
        insertLedger(database, 2L, thisYearDay(6), 0L);

        DailyTokenUsageVO vo = query(database);

        assertEquals(1, vo.days().size(), "零用量的一天不该出现，否则「打开软件没提问」会被算成活跃日");
        assertEquals(thisYearDay(5), vo.days().get(0).day());
        assertEquals(300L, vo.totalTokens());
    }

    @Test
    @DisplayName("窗口只有今年：去年的账本行不得混进来（不是滑动 12 个月）")
    void onlyCurrentYearIsInWindow() {
        H2TestDatabase database = newDatabase("token-calendar-year");
        insertLedger(database, 1L, thisYearDay(3), 111L);
        // 去年 12 月 31 日、明年 1 月 1 日：两端都必须被半开区间挡掉。
        insertLedger(database, 2L, previousYearLastDay(), 222L);
        insertLedger(database, 3L, nextYearFirstDay(), 333L);

        DailyTokenUsageVO vo = query(database);

        assertEquals(1, vo.days().size(), "跨年两侧的账本行都不属于今年窗口");
        assertEquals(111L, vo.totalTokens());
        assertEquals(thisYear(), vo.year());
        assertTrue(vo.days().stream().allMatch(point -> point.day().startsWith(String.valueOf(thisYear()))),
                "返回的每一天都必须落在今年");
    }

    @Test
    @DisplayName("读的是账本不是 chat_turn：删会话（chat_turn 清空）后热力图不变浅")
    void readsLedgerNotChatTurns() {
        H2TestDatabase database = newDatabase("token-calendar-detached");
        insertLedger(database, 1L, thisYearDay(8), 512L);
        // chat_turn 里塞一条用量大得多的轮次：若实现偷懒读 chat_turn，断言会立刻偏。
        database.execute("INSERT INTO chat_turn (id, session_id, status, total_token_count,"
                + " started_at, completed_at) VALUES (900, 1, 'COMPLETED', 999999,"
                + " TIMESTAMP '2026-01-08 02:00:00', TIMESTAMP '2026-01-08 02:01:00')");

        assertEquals(512L, query(database).totalTokens(), "chat_turn 不是热力图的数据源");

        database.execute("DELETE FROM chat_turn");
        assertEquals(512L, query(database).totalTokens(), "删会话是「不看了」，热力图不该跟着变浅");
    }

    @Test
    @DisplayName("今年还没有任何用量时返回空 days，不伪造零值数据")
    void emptyWindowReturnsNoDays() {
        H2TestDatabase database = newDatabase("token-calendar-empty");

        DailyTokenUsageVO vo = query(database);

        assertTrue(vo.days().isEmpty(), "没有任何账本行时 days 必须为空");
        assertEquals(0L, vo.totalTokens());
        assertEquals(0L, vo.maxDailyTokens());
        assertTrue(vo.days().stream().noneMatch((DailyTokenUsagePointVO point) -> point.tokens() == 0L),
                "空窗口不得混入零值格子：前端要靠「无实例」区分「没用」与「没数据」");
    }

    @Test
    @DisplayName("V25 迁移脚本真的建出了按天索引")
    void ledgerDayIndexExists() {
        H2TestDatabase database = newDatabase("token-calendar-index");
        String count = database.queryString("SELECT CAST(COUNT(1) AS VARCHAR) FROM INFORMATION_SCHEMA.INDEXES"
                + " WHERE INDEX_NAME = 'IDX_TOKEN_USAGE_LEDGER_DAY'");
        assertEquals("1", count, "缺少 stat_day 索引时整年聚合会退化为全表扫描");
    }

    // ------------------------------------------------------------------
    // 夹具
    // ------------------------------------------------------------------

    private DailyTokenUsageVO query(H2TestDatabase database) {
        TokenUsageStatsServiceImpl service = StatsServiceFixture.service(database);
        return service.dailyUsage(null, TokenUsageStatsQuery.defaults()).getData();
    }

    /** 直接写账本：本用例验的是「按天聚合」这条 SQL，结算链路已由 {@link TokenUsageSettlementTest} 覆盖。 */
    private void insertLedger(H2TestDatabase database, long turnId, String statDay, long totalTokens) {
        database.execute("INSERT INTO token_usage_ledger (turn_id, session_id, stat_day,"
                + " input_tokens, output_tokens, total_tokens, cache_tokens, reasoning_tokens)"
                + " VALUES (" + turnId + ", 1, '" + statDay + "', " + totalTokens + ", 0, "
                + totalTokens + ", 0, 0)");
    }

    private static int thisYear() {
        return LocalDate.now(ZONE).getYear();
    }

    /** 今年的第 {@code dayOfYear} 天：用例只依赖「今年」，不依赖今天是几号。 */
    private static String thisYearDay(int dayOfYear) {
        return LocalDate.of(thisYear(), 1, 1).plusDays(dayOfYear - 1L).toString();
    }

    private static String previousYearLastDay() {
        return LocalDate.of(thisYear() - 1, 12, 31).toString();
    }

    private static String nextYearFirstDay() {
        return LocalDate.of(thisYear() + 1, 1, 1).toString();
    }

    private H2TestDatabase newDatabase(String prefix) {
        H2TestDatabase database = H2TestDatabase.create(prefix);
        databases.add(database);
        return database;
    }
}
