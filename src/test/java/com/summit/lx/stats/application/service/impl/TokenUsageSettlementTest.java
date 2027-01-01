package com.summit.lx.stats.application.service.impl;

import com.summit.lx.shared.support.H2TestDatabase;
import com.summit.lx.stats.StatsServiceFixture;
import com.summit.lx.stats.application.vo.TokenUsageSummaryVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.*;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Token 累计结算的真实 H2 用例。
 *
 * <p>守的是四件最容易写错、也最容易被「看起来能跑」糊过去的事：</p>
 * <ol>
 *   <li><b>重复结算不多算</b>：终态事件会重放（收口脚本重做、resume 后再完成），
 *       结算必须靠「当前值 vs 账本值」的差集判定，写多少次总数都一样；</li>
 *   <li><b>同一轮变大只补差</b>：resume 之后框架带的是该执行的最终用量，同一轮会被
 *       二次收口，补的必须是差值，轮次数不能涨；</li>
 *   <li><b>删会话不回退</b>：{@code chat_turn} 随会话删除，而累计是账单口径 ——
 *       删完再结算，总量一粒都不能少；</li>
 *   <li><b>跨天 resume 不低估峰值</b>：同一轮的时间被搬到次日时，账本里那一行也跟着搬，
 *       所以按天重算得到的是次日的高值；增量状态机会把 600 留在昨天、把差值 500 记到今天，
 *       峰值停在 600 —— 这是本用例防止回归的那个具体 bug。</li>
 * </ol>
 */
class TokenUsageSettlementTest {

    /** 读侧口径：全按配置（设置行为缺省偏好）。 */
    private static final com.summit.lx.stats.application.query.TokenUsageStatsQuery QUERY =
            com.summit.lx.stats.application.query.TokenUsageStatsQuery.defaults();

    /** 用例里的逻辑时区：与生产一致，取本机时区。 */
    private static final ZoneId ZONE = ZoneId.systemDefault();

    private final List<H2TestDatabase> databases = new ArrayList<>();
    private TokenUsageStatsServiceImpl service;

    @BeforeEach
    void setUp() {
        H2TestDatabase database = H2TestDatabase.create("token-usage");
        databases.add(database);
        service = StatsServiceFixture.service(database);
    }

    @AfterEach
    void tearDown() {
        databases.forEach(H2TestDatabase::shutdown);
        databases.clear();
    }

    @Test
    @DisplayName("重复结算幂等：跑两遍与跑一遍的数字完全一致")
    void settleIsIdempotent() {
        insertTurn(1001L, 100L, "2026-03-01T02:00:00Z", "2026-03-01T02:01:00Z");

        service.settleOnce();
        TokenUsageSummaryVO first = service.currentSummary(QUERY).getData();

        service.settleOnce();
        service.settleOnce();
        TokenUsageSummaryVO again = service.currentSummary(QUERY).getData();

        assertEquals(100L, first.totalTokens(), "首次结算应计入该轮用量");
        assertEquals(1L, first.turnCount());
        assertEquals(first.totalTokens(), again.totalTokens(), "重复结算不得累加");
        assertEquals(first.turnCount(), again.turnCount(), "重复结算不得增加轮次数");
    }

    @Test
    @DisplayName("同一轮用量变大：只补差值，轮次数不变（resume 后再收口的真实形态）")
    void largerUsageOnSameTurnOnlyCountsTheDifference() {
        insertTurn(1001L, 100L, "2026-03-01T02:00:00Z", "2026-03-01T02:01:00Z");
        service.settleOnce();
        assertEquals(100L, service.currentSummary(QUERY).getData().totalTokens());

        // resume 之后框架带着最终用量再次收口：同一轮，值从 100 变成 260。
        updateTurnTotal(1001L, 260L, 210L, 50L);
        service.settleOnce();

        TokenUsageSummaryVO settled = service.currentSummary(QUERY).getData();
        assertEquals(260L, settled.totalTokens(), "必须补上 160 的增量，而不是再加一次 260");
        assertEquals(1L, settled.turnCount(), "同一轮不得被算成两轮");
        assertEquals(210L, settled.inputTokens());
        assertEquals(50L, settled.outputTokens());
    }

    @Test
    @DisplayName("删会话（chat_turn 被级联删除）后再结算：历史累计与热力图都不回退")
    void purgingSessionsDoesNotReduceTotals() {
        String today = LocalDate.now(ZONE).toString();
        insertTurnOnLocalDay(1001L, 400L, today);
        insertTurnOnLocalDay(1002L, 600L, today);
        service.settleOnce();
        assertEquals(1000L, service.currentSummary(QUERY).getData().totalTokens());
        assertEquals(1000L, service.dailyUsage(null, QUERY).getData().totalTokens());

        // SessionDataPurger#purge 的真实动作：轮次行随会话一起删掉。
        databases.get(0).execute("DELETE FROM chat_turn");
        service.settleOnce();

        TokenUsageSummaryVO afterPurge = service.currentSummary(QUERY).getData();
        assertEquals(1000L, afterPurge.totalTokens(), "删会话是「不看了」，不是「没花过」");
        assertEquals(2L, afterPurge.turnCount());
        assertEquals(1000L, service.dailyUsage(null, QUERY).getData().totalTokens(),
                "热力图读账本，删会话后当天用量同样不能变浅");
    }

    @Test
    @DisplayName("峰值与连续天数按本地日重算：同一天累加、断档归 1")
    void peakAndStreakFollowLocalDays() {
        LocalDate today = LocalDate.now(ZONE);
        LocalDate yesterday = today.minusDays(1);
        LocalDate staleDay = today.minusDays(4);
        // 「昨天」落在上一年时无法在当年窗口内构造连续两天（1 月 1 日当天），跳过而不是伪造日期。
        assumeTrue(yesterday.getYear() == today.getYear(),
                "跨年当天无法在当年窗口内构造「昨天」");

        // 断档的旧日子先计入：连续天数从 1 重新起步。
        insertTurnOnLocalDay(2001L, 50L, staleDay.toString());
        // 昨天 + 今天连成 2 天，且今天一天 300 是峰值。
        insertTurnOnLocalDay(2002L, 120L, yesterday.toString());
        insertTurnOnLocalDay(2003L, 180L, today.toString());
        insertTurnOnLocalDay(2004L, 120L, today.toString());

        service.settleOnce();
        TokenUsageSummaryVO settled = service.currentSummary(QUERY).getData();

        assertEquals(470L, settled.totalTokens());
        assertEquals(300L, settled.peakDailyTokens(), "峰值取单日本地日合计，不是单轮最大值");
        assertEquals(2L, settled.longestStreakDays(), "昨天与今天相邻，最长连续 2 天");
        assertEquals(2L, settled.currentStreakDays(), "今天与昨天都用了，当前连续 2 天");
        assertEquals(300L, settled.todayTokens());
    }

    @Test
    @DisplayName("跨天 resume：同一轮搬到次日，峰值取次日合计（曾低估为 600）")
    void crossDayResumeDoesNotUnderestimatePeak() {
        LocalDate today = LocalDate.now(ZONE);
        LocalDate yesterday = today.minusDays(1);
        assumeTrue(yesterday.getYear() == today.getYear(),
                "跨年当天无法在当年窗口内构造「昨天」");

        // 昨天首次收口：600。
        insertTurnOnLocalDay(1001L, 600L, yesterday.toString());
        service.settleOnce();
        assertEquals(600L, service.currentSummary(QUERY).getData().peakDailyTokens());

        // resume 之后再收口：同一轮的完成时间被搬到今天，用量变成 1100。
        // 账本按 turn_id 覆盖写 ⇒ 今天这一行直接是 1100，昨天不再有这一轮。
        moveTurnToLocalDay(1001L, today.toString());
        updateTurnTotal(1001L, 1100L, 900L, 200L);
        service.settleOnce();

        TokenUsageSummaryVO settled = service.currentSummary(QUERY).getData();
        assertEquals(1100L, settled.totalTokens(), "同一轮只补差值：600 → 1100");
        assertEquals(1100L, settled.peakDailyTokens(),
                "峰值必须按账本重算：增量状态机会把 600 留在昨天、把差值记在今天，峰值停在 600");
        assertEquals(1100L, settled.todayTokens(), "今天这一天的合计就是 1100");
        assertEquals(1100L, service.dailyUsage(null, QUERY).getData().maxDailyTokens(),
                "热力图最亮的那一格与统计条的峰值必须来自同一份聚合");
    }

    @Test
    @DisplayName("任务用时取最长一轮；未采集到用量的轮次（total 为 NULL）不计入")
    void longestTaskDurationAndNullUsage() {
        insertTurn(3001L, 10L, "2026-03-01T02:00:00Z", "2026-03-01T02:00:30Z");
        insertTurn(3002L, 20L, "2026-03-01T03:00:00Z", "2026-03-01T04:15:00Z");
        // 未采集到：total_token_count 为 NULL，必须当作「不知道」，不能当作 0 计入。
        databases.get(0).execute("INSERT INTO chat_turn (id, session_id, status, started_at, completed_at)"
                + " VALUES (3003, 1, 'COMPLETED', TIMESTAMP '2026-03-01 05:00:00',"
                + " TIMESTAMP '2026-03-01 05:00:05')");

        service.settleOnce();
        TokenUsageSummaryVO settled = service.currentSummary(QUERY).getData();

        assertEquals(30L, settled.totalTokens(), "只有两轮有用量，NULL 那轮不得计入");
        assertEquals(2L, settled.turnCount());
        assertEquals(75L * 60L * 1000L, settled.longestTaskMillis(), "最长任务用时取 75 分钟那一轮");
    }

    @Test
    @DisplayName("会话分叉复制出的轮次不参与结算：账单按真实消耗算，不因复制翻倍")
    void branchedTurnsAreNotSettled() {
        insertTurn(1001L, 100L, "2026-03-01T02:00:00Z", "2026-03-01T02:01:00Z");
        // 分叉复制：同一笔消耗被整行复制到新会话，主键是新的、用量列原样保留。
        databases.get(0).execute("INSERT INTO chat_turn (id, session_id, status,"
                + " input_token_count, output_token_count, total_token_count,"
                + " started_at, completed_at, branch_source_turn_id) VALUES ("
                + "1002, 2, 'COMPLETED', 100, 50, 100,"
                + " TIMESTAMP '" + utcWallClock(Instant.parse("2026-03-01T02:00:00Z")) + "',"
                + " TIMESTAMP '" + utcWallClock(Instant.parse("2026-03-01T02:01:00Z")) + "', 1001)");

        service.settleOnce();
        TokenUsageSummaryVO settled = service.currentSummary(QUERY).getData();

        assertEquals(100L, settled.totalTokens(), "复制行不是新消耗，总量不得翻倍");
        assertEquals(1L, settled.turnCount(), "同一笔消耗只能算一轮");
    }

    @Test
    @DisplayName("重置统计：读数归零，再次结算不会把清空前的轮次写回来")
    void resetClearsLedgerAndStaysCleared() {
        // 清空前的这一轮必须真的在「此刻之前」：章具原本把它放在今天的本地正午，
        // 而清空水位是 Instant.now()。测试一旦跑在正午之前（UTC runner 的早班就是），
        // 那一轮就落在水位之后，对账把它写回来，用例假红。
        Instant beforeReset = Instant.now().minusSeconds(60);
        insertTurn(1001L, 400L, beforeReset.minusSeconds(60).toString(), beforeReset.toString());
        service.settleOnce();
        assertEquals(400L, service.currentSummary(QUERY).getData().totalTokens());

        service.resetUsage();

        assertEquals(0L, service.currentSummary(QUERY).getData().totalTokens(), "重置后累计读数归零");
        assertEquals(0L, service.dailyUsage(null, QUERY).getData().totalTokens(), "热力图与累计同源，一起归零");

        // 结算是对账：chat_turn 一直在库里，清空水位必须挡住旧轮次，否则一次结算就又回来了
        service.settleOnce();
        assertEquals(0L, service.currentSummary(QUERY).getData().totalTokens(),
                "清空前的轮次不得被下一次对账写回账本");

        // 清空之后发生的轮次照常计入
        Instant afterReset = Instant.now().plusSeconds(60);
        insertTurn(2001L, 70L, afterReset.toString(), afterReset.plusSeconds(60).toString());
        service.settleOnce();
        TokenUsageSummaryVO settled = service.currentSummary(QUERY).getData();
        assertEquals(70L, settled.totalTokens(), "清空后新发生的轮次必须能入账");
        assertEquals(1L, settled.turnCount());
    }

    @Test
    @DisplayName("终态时刻与用时变了（Token 没变）也要重新入账")
    void completedAtAndTaskMillisChangeIsResettled() {
        insertTurn(1001L, 100L, "2026-03-01T02:00:00Z", "2026-03-01T02:01:00Z");
        service.settleOnce();
        assertEquals(60_000L, service.currentSummary(QUERY).getData().longestTaskMillis());

        // resume 之后再收口：没再调模型（Token 没变），但这一轮拖到一个小时后才结束。
        databases.get(0).execute("UPDATE chat_turn SET completed_at = TIMESTAMP '"
                + utcWallClock(Instant.parse("2026-03-01T03:00:00Z")) + "' WHERE id = 1001");
        service.settleOnce();

        TokenUsageSummaryVO settled = service.currentSummary(QUERY).getData();
        assertEquals(100L, settled.totalTokens(), "Token 没变，总量不得变化");
        assertEquals(1L, settled.turnCount());
        assertEquals(60L * 60L * 1000L, settled.longestTaskMillis(),
                "completed_at 变了必须重新入账，否则账本里的用时永远停在上一次的 1 分钟");
    }

    @Test
    @DisplayName("累计用量条的峰值与连续天数走全历史：跨年那段连续不被截断")
    void peakAndStreakSpanYearBoundary() {
        LocalDate today = LocalDate.now(ZONE);
        // 去年最后一天用量更高 + 今年第一天连上：当年窗口会把峰值算成 900、连续算成 1 天。
        insertTurnOnLocalDay(4001L, 1200L, LocalDate.of(today.getYear() - 1, 12, 31).toString());
        insertTurnOnLocalDay(4002L, 900L, LocalDate.of(today.getYear(), 1, 1).toString());

        service.settleOnce();
        TokenUsageSummaryVO settled = service.currentSummary(QUERY).getData();

        assertEquals(2100L, settled.totalTokens());
        assertEquals(1200L, settled.peakDailyTokens(), "峰值是全历史单日最高，不能只看当年");
        assertEquals(2L, settled.longestStreakDays(), "去年 12-31 与今年 01-01 是连着的两天");
    }

    @Test
    @DisplayName("负耗时（时钟回拨）不反复触发重结")
    void negativeTaskDurationDoesNotLoopReconcile() {
        insertTurn(5001L, 100L, "2026-03-01T02:05:00Z", "2026-03-01T02:01:00Z");

        service.settleOnce();
        TokenUsageSummaryVO settled = service.currentSummary(QUERY).getData();
        assertEquals(100L, settled.totalTokens());
        assertEquals(0L, settled.longestTaskMillis());

        String versionSql = "SELECT CAST(version AS VARCHAR) FROM token_usage_summary WHERE id = 1";
        String versionAfterFirst = databases.get(0).queryString(versionSql);

        service.settleOnce();
        assertEquals(versionAfterFirst, databases.get(0).queryString(versionSql),
                "负耗时在领域侧归为 null，再次对账不得把它判成待结算");
    }

    // ------------------------------------------------------------------
    // 夹具
    // ------------------------------------------------------------------

    /** 插入一轮已完成的对话；入参是两个 ISO-8601 瞬时。 */
    private void insertTurn(Long id, Long totalTokens, String startUtc, String endUtc) {
        String sql = "INSERT INTO chat_turn (id, session_id, status,"
                + " input_token_count, output_token_count, total_token_count,"
                + " started_at, completed_at) VALUES ("
                + id + ", 1, 'COMPLETED', " + totalTokens + ", " + (totalTokens / 2) + ", " + totalTokens + ", "
                + "TIMESTAMP '" + utcWallClock(Instant.parse(startUtc)) + "', "
                + "TIMESTAMP '" + utcWallClock(Instant.parse(endUtc)) + "')";
        databases.get(0).execute(sql);
    }

    /** 插入一轮落在指定本地日正午的对话（避开时区边界造成的「差一天」假失败）。 */
    private void insertTurnOnLocalDay(Long id, Long totalTokens, String localDay) {
        Instant noon = LocalDate.parse(localDay).atTime(12, 0).atZone(ZONE).toInstant();
        insertTurn(id, totalTokens, noon.toString(), noon.plusSeconds(60).toString());
    }

    /** 把已存在的一轮搬到另一个本地日（模拟 resume 后完成时间变化）。 */
    private void moveTurnToLocalDay(Long id, String localDay) {
        Instant noon = LocalDate.parse(localDay).atTime(12, 0).atZone(ZONE).toInstant();
        databases.get(0).execute("UPDATE chat_turn SET completed_at = TIMESTAMP '"
                + utcWallClock(noon.plusSeconds(60)) + "' WHERE id = " + id);
    }

    /** 模拟 resume 后用量被覆盖写：总量、输入、输出同时变大。 */
    private void updateTurnTotal(Long id, long totalTokens, long inputTokens, long outputTokens) {
        databases.get(0).execute("UPDATE chat_turn SET total_token_count = " + totalTokens
                + ", input_token_count = " + inputTokens
                + ", output_token_count = " + outputTokens
                + " WHERE id = " + id);
    }

    /** 转成库内 UTC 墙钟形态（连接串 INIT 已把时区锁成 UTC）。 */
    private static String utcWallClock(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC).toString().replace('T', ' ');
    }
}
