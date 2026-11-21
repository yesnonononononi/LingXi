package com.summit.dp.turn;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.summit.dp.shared.persistence.MyBatisTypeHandlers;
import com.summit.dp.shared.support.H2TestDatabase;
import com.summit.dp.turn.domain.model.ChatTurn;
import com.summit.dp.turn.domain.model.SubmitMode;
import com.summit.dp.turn.domain.model.TurnAcceptSnapshot;
import com.summit.dp.turn.domain.model.TurnModelSnapshot;
import com.summit.dp.turn.infrastructure.persistence.mapper.ChatTurnMapper;
import com.summit.dp.turn.infrastructure.persistence.repository.ChatTurnRepositoryImpl;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 轮次的发送意图与目标快照：必须**真的落库并读得回来**。
 *
 * <p>这两列存在的唯一理由是「事后还能分清哪条消息是计划模式发的、哪一轮在目标下跑的」。
 * 只在前端记住或只在内存里传，刷新一次就没了 —— 所以这里用真 H2 走一遍往返。</p>
 */
class ChatTurnSubmitModeTest {

    private static final long SESSION_ID = 500L;
    private static final long GOAL_ID = 77L;

    private H2TestDatabase database;
    private ChatTurnRepositoryImpl repository;

    @BeforeEach
    void setup() throws Exception {
        database = H2TestDatabase.create("ChatTurnSubmitModeTest");
        MybatisConfiguration configuration = new MybatisConfiguration();
        MyBatisTypeHandlers.registerAll(configuration);
        configuration.setMapUnderscoreToCamelCase(false);
        configuration.addMapper(ChatTurnMapper.class);
        MybatisSqlSessionFactoryBean factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(database);
        factory.setConfiguration(configuration);
        SqlSessionFactory sessionFactory = factory.getObject();
        repository = new ChatTurnRepositoryImpl(H2TestDatabase.sqlSession(sessionFactory).getMapper(ChatTurnMapper.class));
    }

    @AfterEach
    void shutdown() {
        database.shutdown();
    }

    @Test
    @DisplayName("计划模式 + 目标：两列随轮次落库，读回来一模一样")
    void planModeAndGoalRoundTrip() {
        ChatTurn turn = ChatTurn.accept(7001L, SESSION_ID, null,
                new TurnAcceptSnapshot(TurnModelSnapshot.of("deepseek-chat", "deepseek", null),
                        SubmitMode.PLAN, GOAL_ID));
        repository.save(turn);

        ChatTurn loaded = repository.findById(7001L).orElseThrow();
        assertEquals(SubmitMode.PLAN, loaded.getSubmitMode(), "发送意图丢了，历史里就分不清哪条是计划模式发的");
        assertEquals(GOAL_ID, loaded.getGoalId(), "目标归属丢了，就说不清这一轮在为哪个目标干活");
    }

    @Test
    @DisplayName("子 Agent 委派轮：普通提问且不挂调用方的目标")
    void delegationTurnIsPlain() {
        ChatTurn turn = ChatTurn.accept(7002L, SESSION_ID, 6001L,
                TurnAcceptSnapshot.plain(TurnModelSnapshot.of(null, null, null)));
        repository.save(turn);

        ChatTurn loaded = repository.findById(7002L).orElseThrow();
        assertEquals(SubmitMode.AUTO, loaded.getSubmitMode(), "委派不是用户发起的计划请求");
        assertNull(loaded.getGoalId(), "委派轮不继承调用方的目标");
        assertEquals(false, loaded.getSubmitMode().isMarked(), "普通提问不标模式：每条挂个 /auto 只是噪音");
    }

    @Test
    @DisplayName("库里的非法模式值读回 AUTO，不抛异常把历史打挂")
    void unknownStoredModeFallsBackToAuto() {
        ChatTurn turn = ChatTurn.accept(7003L, SESSION_ID, null, TurnAcceptSnapshot.plain(null));
        repository.save(turn);
        database.execute("UPDATE chat_turn SET submit_mode = 'LEGACY_TYPO' WHERE id = 7003");

        ChatTurn loaded = repository.findById(7003L).orElseThrow();
        assertEquals(SubmitMode.AUTO, loaded.getSubmitMode(), "读路径不许因为一个脏枚举值炸掉整个历史页");
    }
}
