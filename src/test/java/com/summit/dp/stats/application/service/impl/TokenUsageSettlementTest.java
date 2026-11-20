package com.summit.dp.stats.application.service.impl;

import com.summit.dp.shared.concurrent.ManagedAsyncExecutor;
import com.summit.dp.shared.support.H2TestDatabase;
import com.summit.dp.stats.application.vo.TokenUsageSummaryVO;
import com.summit.dp.stats.infrastructure.persistence.mapper.TokenUsageLedgerMapper;
import com.summit.dp.stats.infrastructure.persistence.mapper.TokenUsageSummaryMapper;
import com.summit.dp.stats.infrastructure.persistence.mapper.TurnUsageReconcileMapper;
import com.summit.dp.stats.infrastructure.repository.TokenUsageLedgerRepositoryImpl;
import com.summit.dp.stats.infrastructure.repository.TokenUsageReconcileRepositoryImpl;
import com.summit.dp.stats.infrastructure.repository.TokenUsageSummaryRepositoryImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Token 累计结算的真实 H2 用例。
 *
 * <p>守的是三件最容易写错、也最容易被「看起来能跑」糊过去的事：</p>
 * <ol>
 *   <li><b>重复结算不多算</b>：终态事件会重放（收口脚本重做、resume 后再完成），
 *       结算必须靠「当前值 vs 账本值」的差集判定，写多少次总数都一样；</li>
 *   <li><b>同一轮变大只补差</b>：resume 之后框架带的是该执行的最终用量，同一轮会被
 *       二次收口，补的必须是差值，轮次数不能涨；</li>
 *   <li><b>删会话不回退</b>：{@code chat_turn} 随会话删除，而累计是账单口径 ——
 *       删完再结算，总量一粒都不能少。</li>
 * </ol>
 */
class TokenUsageSettlementTest {

    /** 用例里的逻辑时区：与生产一致，取本机时区。 */
    private static final ZoneId ZONE = ZoneId.systemDefault();

    private final List<H2TestDatabase> databases = new ArrayList<>();
    private TokenUsageStatsServiceImpl service;

    @BeforeEach
    void setUp() {
        H2TestDatabase database = H2TestDatabase.create("token-usage");
        databases.add(database);
        SqlSessionTemplate session = H2TestDatabase.sqlSession(database.sessionFactory(
                TurnUsageReconcileMapper.class, TokenUsageLedgerMapper.class, TokenUsageSummaryMapper.class));
        service = new TokenUsageStatsServiceImpl(
                new TokenUsageReconcileRepositoryImpl(session.getMapper(TurnUsageReconcileMapper.class)),
                new TokenUsageLedgerRepositoryImpl(session.getMapper(TokenUsageLedgerMapper.class)),
                new TokenUsageSummaryRepositoryImpl(session.getMapper(TokenUsageSummaryMapper.class)),
                new ManagedAsyncExecutor(),
                noTransactionManager());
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
        TokenUsageSummaryVO first = service.currentSummary().getData();

        service.settleOnce();
        service.settleOnce();
        TokenUsageSummaryVO again = service.currentSummary().getData();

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
        assertEquals(100L, service.currentSummary().getData().totalTokens());

        // resume 之后框架带着最终用量再次收口：同一轮，值从 100 变成 260。
        updateTurnTotal(1001L, 260L, 210L, 50L);
        service.settleOnce();

        TokenUsageSummaryVO settled = service.currentSummary().getData();
        assertEquals(260L, settled.totalTokens(), "必须补上 160 的增量，而不是再加一次 260");
        assertEquals(1L, settled.turnCount(), "同一轮不得被算成两轮");
        assertEquals(210L, settled.inputTokens());
        assertEquals(50L, settled.outputTokens());
    }

    @Test
    @DisplayName("删会话（chat_turn 被级联删除）后再结算：历史累计不回退")
    void purgingSessionsDoesNotReduceTotals() {
        insertTurn(1001L, 400L, "2026-03-01T02:00:00Z", "2026-03-01T02:01:00Z");
        insertTurn(1002L, 600L, "2026-03-02T02:00:00Z", "2026-03-02T02:01:00Z");
        service.settleOnce();
        assertEquals(1000L, service.currentSummary().getData().totalTokens());

        // SessionDataPurger#purge 的真实动作：轮次行随会话一起删掉。
        databases.get(0).execute("DELETE FROM chat_turn");
        service.settleOnce();

        TokenUsageSummaryVO afterPurge = service.currentSummary().getData();
        assertEquals(1000L, afterPurge.totalTokens(), "删会话是「不看了」，不是「没花过」");
        assertEquals(2L, afterPurge.turnCount());
    }

    @Test
    @DisplayName("峰值与连续天数：同一天累加、跨天重置、断档归 1")
    void peakAndStreakFollowLocalDays() {
        String today = LocalDate.now(ZONE).toString();
        String yesterday = LocalDate.now(ZONE).minusDays(1).toString();
        String longAgo = LocalDate.now(ZONE).minusDays(10).toString();

        // 断档的旧日子先计入：连续天数从 1 重新起步。
        insertTurnOnLocalDay(2001L, 50L, longAgo);
        // 昨天 + 今天连成 2 天，且今天一天 300 是峰值。
        insertTurnOnLocalDay(2002L, 120L, yesterday);
        insertTurnOnLocalDay(2003L, 180L, today);
        insertTurnOnLocalDay(2004L, 120L, today);

        service.settleOnce();
        TokenUsageSummaryVO settled = service.currentSummary().getData();

        assertEquals(470L, settled.totalTokens());
        assertEquals(300L, settled.peakDailyTokens(), "峰值取单日本地日合计，不是单轮最大值");
        assertEquals(2L, settled.longestStreakDays(), "昨天与今天相邻，最长连续 2 天");
        assertEquals(2L, settled.currentStreakDays());
        assertEquals(300L, settled.todayTokens());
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
        TokenUsageSummaryVO settled = service.currentSummary().getData();

        assertEquals(30L, settled.totalTokens(), "只有两轮有用量，NULL 那轮不得计入");
        assertEquals(2L, settled.turnCount());
        assertEquals(75L * 60L * 1000L, settled.longestTaskMillis(), "最长任务用时取 75 分钟那一轮");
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

    /** 本用例不验事务边界：拿不到事务基础设施时结算只跑一次，语义不变。 */
    private static ObjectProvider<PlatformTransactionManager> noTransactionManager() {
        return new ObjectProvider<>() {
            @Override
            public PlatformTransactionManager getObject() {
                throw new IllegalStateException("用例不提供事务管理器");
            }

            @Override
            public PlatformTransactionManager getIfAvailable() {
                return null;
            }

            @Override
            public Iterator<PlatformTransactionManager> iterator() {
                return List.<PlatformTransactionManager>of().iterator();
            }
        };
    }
}
