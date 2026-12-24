package com.summit.lx.stats.application.service.impl;

import com.summit.lx.shared.event.TokenUsageAlertEvent;
import com.summit.lx.shared.support.H2TestDatabase;import com.summit.lx.stats.StatsServiceFixture;

import com.summit.lx.stats.application.query.TokenUsageBreakdownQuery;
import com.summit.lx.stats.application.query.TokenUsageStatsQuery;
import com.summit.lx.stats.application.vo.DailyTokenUsageVO;
import com.summit.lx.stats.application.vo.TokenUsageBreakdownItemVO;
import com.summit.lx.stats.application.vo.TokenUsageBreakdownVO;
import com.summit.lx.stats.application.vo.TokenUsageSummaryVO;
import com.summit.lx.stats.domain.model.TokenUsageGroupBy;
import com.summit.lx.stats.domain.model.TokenUsageRange;
import com.summit.lx.user_configs.domain.model.ProfileStats;
import com.summit.lx.user_configs.domain.model.UserConfig;
import com.summit.lx.workspace.domain.model.Workspace;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 账本维度扩展后的口径：自动化过滤、业务时区切天、用量分布与单日超限提醒。
 *
 * <p>这四条都是「算错了也不会抛异常、只会安静给错数字」的事，所以每条都钉在可验证的差量上：</p>
 * <ol>
 *   <li>关掉自动化口径时定时任务与子代理要一起消失，但侧栏会话（用户主动发起）必须留着；</li>
 *   <li>切业务时区不是只影响新数据 —— 同一条 UTC 终态时刻在不同时区落在不同的本地日；</li>
 *   <li>分布的长尾收口与占比分母来自同一次聚合，占比之和必须是 1；</li>
 *   <li>提醒按 (本地日, 阈值) 去重：同一天同一阈值只推一次，调高阈值后再次越线允许再推一次。</li>
 * </ol>
 */
class TokenUsageDimensionStatsTest {

    private static final ZoneId ZONE = ZoneId.systemDefault();

    private final List<H2TestDatabase> databases = new ArrayList<>();
    private H2TestDatabase database;

    @BeforeEach
    void setUp() {
        database = H2TestDatabase.create("token-dimension");
        databases.add(database);
    }

    @AfterEach
    void tearDown() {
        databases.forEach(H2TestDatabase::shutdown);
        databases.clear();
    }

    @Test
    @DisplayName("自动化口径：关掉时剔除定时任务与子代理，侧栏会话仍算手动")
    void automationScopeExcludesScheduledAndSubAgent() {
        insertLedger(1L, "2026-03-01", 100L, null, "USER", false);
        insertLedger(2L, "2026-03-01", 200L, null, "SCHEDULED", false);
        insertLedger(3L, "2026-03-01", 300L, null, "USER", true);
        insertLedger(4L, "2026-03-01", 400L, null, "SIDE", false);

        TokenUsageStatsServiceImpl service = StatsServiceFixture.service(database);

        TokenUsageSummaryVO withAutomation =
                service.currentSummary(new TokenUsageStatsQuery(true, null)).getData();
        TokenUsageSummaryVO manualOnly =
                service.currentSummary(new TokenUsageStatsQuery(false, null)).getData();

        assertEquals(1000L, withAutomation.totalTokens(), "含自动化时四轮全算");
        assertEquals(4L, withAutomation.turnCount());
        assertEquals(500L, manualOnly.totalTokens(), "剔除定时任务（200）与子代理（300），侧栏会话（400）留下");
        assertEquals(2L, manualOnly.turnCount(), "口径变了，轮次数跟着变，不是只改总量");
    }

    @Test
    @DisplayName("业务时区切天：同一条 UTC 终态时刻在东八区落到次日，在 UTC 仍是当日")
    void businessTimeZoneReslicesDays() {
        // UTC 2026-01-01 16:30 = 东八区 2026-01-02 00:30。
        insertLedger(1L, "2026-01-01", 50L, Instant.parse("2026-01-01T16:30:00Z"), "USER", false);
        TokenUsageStatsServiceImpl service = StatsServiceFixture.service(database);

        DailyTokenUsageVO shanghai =
                service.dailyUsage(2026, new TokenUsageStatsQuery(true, "Asia/Shanghai")).getData();
        DailyTokenUsageVO utc =
                service.dailyUsage(2026, new TokenUsageStatsQuery(true, "UTC")).getData();

        assertEquals("2026-01-02", shanghai.days().get(0).day(), "东八区已经是次日零点三十");
        assertEquals("2026-01-01", utc.days().get(0).day(), "UTC 视角仍落在当日");
        assertEquals(50L, shanghai.totalTokens(), "切天只换日期，不改总量");
        assertEquals(50L, utc.totalTokens());
    }

    @Test
    @DisplayName("用量分布：按模型降序、长尾收口到其他、占比之和为 1，工作区名可反查")
    void breakdownGroupsWithTailAndWorkspaceNames() {
        insertLedger(1L, "2026-03-01", 60L, null, "USER", false, "claude-sonnet-4", 40L, 20L);
        insertLedger(2L, "2026-03-01", 30L, null, "USER", false, "gpt-5", 30L, 0L);
        insertLedger(3L, "2026-03-01", 10L, null, "USER", false, null, 10L, 0L);

        // 目录一律走 Path 归一（Windows 上是 \，Linux 上是 /）：夹具与断言取同一个形态。
        String alphaCwd = Path.of("/work", "alpha").toString();
        List<Workspace> workspaces = List.of(new Workspace(1L, "Alpha", alphaCwd));
        TokenUsageStatsServiceImpl service =
                StatsServiceFixture.service(database, null, workspaces, new ArrayList<>());

        TokenUsageBreakdownVO byModel = service.breakdown(new TokenUsageBreakdownQuery(
                TokenUsageGroupBy.MODEL, TokenUsageRange.ALL,
                new TokenUsageStatsQuery(true, null), 2)).getData();

        assertEquals(100L, byModel.totalTokens());
        assertEquals(3, byModel.items().size(), "超过 limit=2 的部分收口成第 3 项「其他」");
        TokenUsageBreakdownItemVO top = byModel.items().get(0);
        assertEquals("claude-sonnet-4", top.key());
        assertEquals(60L, top.totalTokens(), "按用量降序，最大的一项在最前");
        assertEquals(0.6d, top.shareRatio(), 1e-6);
        assertEquals(0.5d, top.cacheHitRate(), 1e-6, "cache 20 / max(input 40, cache 20) = 0.5");
        assertNull(top.secondaryLabel(), "模型项不给 provider 副标题（新轮次它恒为空）");

        TokenUsageBreakdownItemVO other = byModel.items().get(2);
        assertEquals("OTHER", other.key(), "长尾收口项用固定键，文案由前端映射");
        assertNull(other.label(), "合成项不产出文案");
        assertEquals(10L, other.totalTokens(), "gpt-5 被 limit 挤出后并入其他");

        double shareSum = byModel.items().stream().mapToDouble(TokenUsageBreakdownItemVO::shareRatio).sum();
        assertEquals(1.0d, shareSum, 1e-6, "各项占比之和必须为 1，分母是窗口内总量");

        // 工作区维度：命中 workspaces.json 反查名字，未绑定归 UNBOUND。
        insertLedger(4L, "2026-03-01", 70L, null, "USER", false, "gpt-5", 70L, 0L, alphaCwd);
        TokenUsageBreakdownVO byWorkspace = service.breakdown(new TokenUsageBreakdownQuery(
                TokenUsageGroupBy.WORKSPACE, TokenUsageRange.ALL,
                new TokenUsageStatsQuery(true, null), null)).getData();

        TokenUsageBreakdownItemVO named = byWorkspace.items().stream()
                .filter(item -> alphaCwd.equals(item.key()))
                .findFirst().orElseThrow();
        assertEquals(alphaCwd, named.key());
        assertEquals("Alpha", named.label(), "展示名优先取工作区名");
        assertEquals(alphaCwd, named.secondaryLabel(), "次要说明保留规范化目录");
        assertTrue(byWorkspace.items().stream().anyMatch(item -> "UNBOUND".equals(item.key())),
                "未绑定工作区的轮次归到 UNBOUND，不能凭空造一个目录名");
    }

    @Test
    @DisplayName("单日超限提醒：同 (日, 阈值) 只推一次，阈值调高后再次越线允许再推")
    void dailyAlertFiresOncePerThresholdPerDay() {
        List<Object> events = new ArrayList<>();
        LocalDate today = LocalDate.now(ZONE);

        insertTurnOnLocalDay(1001L, 200L, today);
        TokenUsageStatsServiceImpl atThreshold100 = StatsServiceFixture.service(database,
                alertConfig(100L), List.of(), events);
        atThreshold100.settleOnce();

        assertEquals(1, events.size(), "今日 200 ≥ 阈值 100，推一次");
        TokenUsageAlertEvent first = (TokenUsageAlertEvent) events.get(0);
        assertEquals(200L, first.todayTokens());
        assertEquals(100L, first.thresholdTokens());
        assertEquals("token-alert:" + today + ":100", first.eventId());

        // 同日再来一轮：用量继续涨，但 (本地日, 阈值) 没变 ⇒ 不重复提醒。
        insertTurnOnLocalDay(1002L, 50L, today);
        atThreshold100.settleOnce();
        assertEquals(1, events.size(), "同一本地日同一阈值只提醒一次");

        // 用户把阈值调到 200：再次越线，属于新的一次提醒。
        insertTurnOnLocalDay(1003L, 10L, today);
        StatsServiceFixture.service(database, alertConfig(200L), List.of(), events).settleOnce();
        assertEquals(2, events.size(), "阈值变了就是新的一次越线，去重水位挡不住它");
        assertEquals(200L, ((TokenUsageAlertEvent) events.get(1)).thresholdTokens());
    }

    // ------------------------------------------------------------------
    // 夹具
    // ------------------------------------------------------------------

    private static UserConfig alertConfig(long thresholdTokens) {
        return UserConfig.builder()
                .id(1L)
                .profileStats(ProfileStats.builder()
                        .includeAutomation(true)
                        .dailyAlertEnabled(true)
                        .dailyAlertThresholdTokens(thresholdTokens)
                        .businessTimeZone("SYSTEM")
                        .build())
                .build();
    }

    private void insertLedger(long turnId, String statDay, long totalTokens, Instant completedAt,
                              String sessionSource, boolean subAgent) {
        insertLedger(turnId, statDay, totalTokens, completedAt, sessionSource, subAgent, null,
                totalTokens, 0L, null);
    }

    private void insertLedger(long turnId, String statDay, long totalTokens, Instant completedAt,
                              String sessionSource, boolean subAgent, String modelName,
                              long inputTokens, long cacheTokens) {
        insertLedger(turnId, statDay, totalTokens, completedAt, sessionSource, subAgent, modelName,
                inputTokens, cacheTokens, null);
    }

    /** 直写账本行：本用例验的是读侧口径，结算链路已由 {@code TokenUsageSettlementTest} 覆盖。 */
    private void insertLedger(long turnId, String statDay, long totalTokens, Instant completedAt,
                              String sessionSource, boolean subAgent, String modelName,
                              long inputTokens, long cacheTokens, String workspaceCwd) {
        String completedAtSql = completedAt == null
                ? "NULL"
                : "TIMESTAMP '" + utcWallClock(completedAt) + "'";
        database.execute("INSERT INTO token_usage_ledger (turn_id, session_id, stat_day, input_tokens,"
                + " output_tokens, total_tokens, cache_tokens, reasoning_tokens, completed_at, model_name,"
                + " workspace_cwd, session_source, is_sub_agent) VALUES (" + turnId + ", 1, '" + statDay + "', "
                + inputTokens + ", " + (totalTokens - inputTokens) + ", " + totalTokens + ", "
                + cacheTokens + ", 0, " + completedAtSql + ", "
                + (modelName == null ? "NULL" : "'" + modelName + "'") + ", "
                + (workspaceCwd == null ? "NULL" : "'" + workspaceCwd + "'") + ", "
                + "'" + sessionSource + "', " + subAgent + ")");
    }

    /** 插入一轮落在指定本地日正午的已完成对话（避开时区边界造成的「差一天」假失败）。 */
    private void insertTurnOnLocalDay(long id, long totalTokens, LocalDate localDay) {
        Instant noon = localDay.atTime(12, 0).atZone(ZONE).toInstant();
        database.execute("INSERT INTO chat_turn (id, session_id, status, input_token_count,"
                + " output_token_count, total_token_count, started_at, completed_at) VALUES ("
                + id + ", 1, 'COMPLETED', " + totalTokens + ", 0, " + totalTokens + ","
                + " TIMESTAMP '" + utcWallClock(noon) + "',"
                + " TIMESTAMP '" + utcWallClock(noon.plusSeconds(60)) + "')");
    }

    /** 转成库内 UTC 墙钟形态（连接串 INIT 已把时区锁成 UTC）。 */
    private static String utcWallClock(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC).toString().replace('T', ' ');
    }
}
