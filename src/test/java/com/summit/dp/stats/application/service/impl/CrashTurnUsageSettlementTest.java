package com.summit.dp.stats.application.service.impl;

import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.AgentRuntimeParameters;
import com.summit.core.agent.Execution;
import com.summit.core.conversation.message.TokenUsageEntity;
import com.summit.core.runtime.loop.LoopContext;
import com.summit.core.runtime.loop.LoopMessages;
import com.summit.dp.execution.ExecutionEventMetadata;
import com.summit.dp.shared.support.H2TestDatabase;
import com.summit.dp.stats.StatsServiceFixture;
import com.summit.dp.stats.application.vo.TokenUsageSummaryVO;
import com.summit.dp.turn.application.service.impl.ChatTurnServiceImpl;
import com.summit.dp.turn.infrastructure.persistence.mapper.ChatTurnMapper;
import com.summit.dp.turn.infrastructure.persistence.po.ChatTurnPO;
import com.summit.dp.turn.infrastructure.persistence.repository.ChatTurnRepositoryImpl;
import com.summit.dp.workflow.infrastructure.loop.TurnUsageCheckpointInterceptor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 崩溃执行的用量必须进账本：整条链路用真实 H2 + 真实仓储跑通。
 *
 * <p><b>守的缺陷</b>：用量原来只在「框架终态事件」与「终态收口脚本」两处入账，两者都以执行终结为前提，
 * 于是进程在运行中崩溃时一次都不发生 —— 轮次用量列停在 {@code NULL}，而结算 SQL 明确要求
 * {@code total_token_count IS NOT NULL}，这一轮就从用户账本里彻底消失（统计面板少一段，
 * 且没有任何补偿路径能把它捞回来）。</p>
 *
 * <p><b>修复的两个半边，缺一都不成立</b>：</p>
 * <ol>
 *   <li>轮末滚动落库（{@code TurnUsageCheckpointInterceptor}）：崩溃最多丢正在跑的那一轮；</li>
 *   <li>重启收尸补结束时间后对账（{@code ChatTurnStartupReaper} 触发结算）：结算要求「有结束时间」，
 *       结束时间由收尸写入，所以收尸之后必须对一次账。</li>
 * </ol>
 *
 * <p>中间那条断言（收尸前结算为 0）就是第 2 点的守卫：只有用量、没有结束时间的行不该被计入。</p>
 */
class CrashTurnUsageSettlementTest {

    private static final long EXECUTION_ID = 940_001L;
    private static final String EXECUTION_ID_TEXT = String.valueOf(EXECUTION_ID);
    private static final long TURN_ID = 940_002L;
    private static final long SESSION_ID = 940_003L;

    private static final int TOTAL_TOKENS = 260;
    private static final int INPUT_TOKENS = 200;
    private static final int OUTPUT_TOKENS = 60;

    /** 读侧口径：全按配置。 */
    private static final com.summit.dp.stats.application.query.TokenUsageStatsQuery QUERY =
            com.summit.dp.stats.application.query.TokenUsageStatsQuery.defaults();

    private H2TestDatabase database;
    private ChatTurnMapper chatTurnMapper;
    private ChatTurnServiceImpl turns;
    private TokenUsageStatsServiceImpl stats;

    @BeforeEach
    void setup() {
        database = H2TestDatabase.create("CrashTurnUsageSettlementTest");
        chatTurnMapper = H2TestDatabase.sqlSession(database.sessionFactory(ChatTurnMapper.class))
                .getMapper(ChatTurnMapper.class);
        turns = new ChatTurnServiceImpl(new ChatTurnRepositoryImpl(chatTurnMapper));
        stats = StatsServiceFixture.service(database);
        chatTurnMapper.insert(ChatTurnPO.builder().id(TURN_ID).version(1L).sessionId(SESSION_ID)
                .executionId(EXECUTION_ID).status("RUNNING").createdAt(Instant.now()).build());
    }

    @AfterEach
    void shutdown() {
        database.shutdown();
    }

    @Test
    @DisplayName("崩溃链：轮末落库 → 收尸补结束时间 → 结算入账，用量一粒不少")
    void crashedExecutionUsageReachesTheLedger() {
        TurnUsageCheckpointInterceptor interceptor = new TurnUsageCheckpointInterceptor(turns);

        interceptor.onLoopEnd(context(execution()));

        ChatTurnPO afterRound = chatTurnMapper.selectById(TURN_ID);
        assertNotNull(afterRound);
        assertEquals(Long.valueOf(TOTAL_TOKENS), afterRound.getTotalTokenCount(),
                "轮末必须把累计用量写到轮次上：这是崩溃后唯一留下的用量");
        assertEquals("RUNNING", afterRound.getStatus(), "只写用量，不抢轮次状态机");

        // 崩溃前结算：还没有结束时间，账本不得把它算进来（否则等于凭空造出一次消耗）。
        stats.settleOnce();
        assertNull(chatTurnMapper.selectById(TURN_ID).getCompletedAt(), "崩溃时轮次没有结束时间");
        assertEquals(0L, stats.currentSummary(QUERY).getData().totalTokens(), "没有结束时间的轮次不入账");

        // 重启：收尸补结束时间 + 触发对账（等价于 ChatTurnStartupReaper 的两步）。
        assertEquals(1, turns.reapOrphans(), "崩溃残留的 RUNNING 轮次应被收口");
        assertNotNull(chatTurnMapper.selectById(TURN_ID).getCompletedAt(), "收尸必须补上结束时间");
        stats.settleOnce();

        TokenUsageSummaryVO settled = stats.currentSummary(QUERY).getData();
        assertEquals(TOTAL_TOKENS, settled.totalTokens(), "崩溃执行已消耗的用量必须进账本");
        assertEquals(1L, settled.turnCount());
        assertEquals(INPUT_TOKENS, settled.inputTokens());
        assertEquals(OUTPUT_TOKENS, settled.outputTokens());
    }

    // ------------------------------------------------------------------
    // 夹具
    // ------------------------------------------------------------------

    private static Execution execution() {
        Map<String, Object> eventMetaData =
                Map.of(ExecutionEventMetadata.ROOT_SESSION_ID, String.valueOf(SESSION_ID));
        return Execution.builder().id(EXECUTION_ID_TEXT).agentId("chatAgent")
                .tokenUsage(TokenUsageEntity.of(TOTAL_TOKENS, INPUT_TOKENS, OUTPUT_TOKENS))
                .agentRequest(AgentRequest.builder().executionId(EXECUTION_ID_TEXT)
                        .runtimeParameters(AgentRuntimeParameters.builder()
                                .eventMetaData(eventMetaData).build())
                        .build())
                .build();
    }

    private static LoopContext context(Execution execution) {
        return LoopContext.builder().loopMessages(LoopMessages.builder().execution(execution).build()).build();
    }
}
