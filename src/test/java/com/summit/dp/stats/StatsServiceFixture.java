package com.summit.dp.stats;

import com.summit.dp.shared.concurrent.ManagedAsyncExecutor;
import com.summit.dp.shared.support.H2TestDatabase;
import com.summit.dp.stats.application.service.impl.TokenUsageStatsServiceImpl;
import com.summit.dp.stats.infrastructure.persistence.mapper.TokenUsageCalendarMapper;
import com.summit.dp.stats.infrastructure.persistence.mapper.TokenUsageLedgerMapper;
import com.summit.dp.stats.infrastructure.persistence.mapper.TokenUsageSummaryMapper;
import com.summit.dp.stats.infrastructure.persistence.mapper.TurnUsageReconcileMapper;
import com.summit.dp.stats.infrastructure.repository.TokenUsageCalendarRepositoryImpl;
import com.summit.dp.stats.infrastructure.repository.TokenUsageLedgerRepositoryImpl;
import com.summit.dp.stats.infrastructure.repository.TokenUsageReconcileRepositoryImpl;
import com.summit.dp.stats.infrastructure.repository.TokenUsageSummaryRepositoryImpl;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.Iterator;
import java.util.List;

/**
 * Token 统计用例共用的装配。
 *
 * <p>结算用例与「按天聚合」用例要的是同一个服务（同一个聚合口径不允许两套实现，
 * 用例里也一样）。把装配抽出来后，新增一个依赖只改这一处 —— 否则每加一个仓储，
 * 两个用例都要各自跟上，漏一处就是「测试红得莫名其妙」。</p>
 */
public final class StatsServiceFixture {

    private StatsServiceFixture() {
    }

    /**
     * 在给定库上装配真实仓储的服务实例。
     *
     * @param database 已建好 schema 的 H2 库
     * @return 服务实例（后台线程用真实执行器，用例通过包级可见的 settleOnce 同步驱动）
     */
    public static TokenUsageStatsServiceImpl service(H2TestDatabase database) {
        SqlSessionTemplate session = H2TestDatabase.sqlSession(database.sessionFactory(
                TurnUsageReconcileMapper.class, TokenUsageLedgerMapper.class,
                TokenUsageSummaryMapper.class, TokenUsageCalendarMapper.class));
        return new TokenUsageStatsServiceImpl(
                new TokenUsageReconcileRepositoryImpl(session.getMapper(TurnUsageReconcileMapper.class)),
                new TokenUsageLedgerRepositoryImpl(session.getMapper(TokenUsageLedgerMapper.class)),
                new TokenUsageSummaryRepositoryImpl(session.getMapper(TokenUsageSummaryMapper.class)),
                new TokenUsageCalendarRepositoryImpl(session.getMapper(TokenUsageCalendarMapper.class)),
                new ManagedAsyncExecutor(),
                noTransactionManager());
    }

    /**
     * 不提供事务管理器。
     *
     * <p>用例不验事务边界：拿不到事务基础设施时结算只跑一次、不做重试，语义不变。</p>
     *
     * @return 永远取不到事务管理器的 provider
     */
    public static ObjectProvider<PlatformTransactionManager> noTransactionManager() {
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
