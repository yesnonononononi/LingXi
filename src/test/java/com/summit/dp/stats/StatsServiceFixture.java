package com.summit.dp.stats;

import com.summit.dp.shared.concurrent.ManagedAsyncExecutor;
import com.summit.dp.shared.support.H2TestDatabase;
import com.summit.dp.stats.application.service.impl.TokenUsageStatsServiceImpl;
import com.summit.dp.stats.infrastructure.persistence.mapper.TokenUsageLedgerMapper;
import com.summit.dp.stats.infrastructure.persistence.mapper.TokenUsageSummaryMapper;
import com.summit.dp.stats.infrastructure.persistence.mapper.TurnUsageReconcileMapper;
import com.summit.dp.stats.infrastructure.repository.TokenUsageLedgerRepositoryImpl;
import com.summit.dp.stats.infrastructure.repository.TokenUsageReconcileRepositoryImpl;
import com.summit.dp.stats.infrastructure.repository.TokenUsageSummaryRepositoryImpl;
import com.summit.dp.user_configs.domain.model.UserConfig;
import com.summit.dp.user_configs.domain.repository.UserConfigRepository;
import com.summit.dp.workspace.domain.model.Workspace;
import com.summit.dp.workspace.domain.repository.WorkspaceRepository;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.Iterator;
import java.util.List;
import java.util.Optional;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Token 统计用例共用的装配。
 *
 * <p>结算用例与「按天聚合」用例要的是同一个服务（同一个聚合口径不允许两套实现，
 * 用例里也一样）。把装配抽出来后，新增一个依赖只改这一处 —— 否则每加一个仓储，
 * 两个用例都要各自跟上，漏一处就是「测试红得莫名其妙」。</p>
 *
 * <p>用户偏好与工作区是外部 JSON 文件（{@code config/settings.json} / {@code workspaces.json}），
 * 用例里用桩替掉：统计口径的缺省值（计入自动化、系统时区）与「没有工作区」就是它们的默认态。</p>
 */
public final class StatsServiceFixture {

    private StatsServiceFixture() {
    }

    /**
     * 用默认偏好（计入自动化、系统时区、提醒关闭）装配服务。
     *
     * @param database 已建好 schema 的 H2 库
     * @return 服务实例（后台线程用真实执行器，用例通过包级可见的 settleOnce 同步驱动）
     */
    public static TokenUsageStatsServiceImpl service(H2TestDatabase database) {
        return service(database, null, List.of(), new java.util.ArrayList<>());
    }

    /**
     * 带偏好与事件收集器装配服务。
     *
     * @param database   已建好 schema 的 H2 库
     * @param config     设置行；{@code null} 表示库里没有设置行（全部取默认）
     * @param workspaces 已登记工作区（按工作区分组时用来反查名字）
     * @param events     事件收集器；服务发布的事件会追加到这里
     * @return 服务实例
     */
    public static TokenUsageStatsServiceImpl service(H2TestDatabase database, UserConfig config,
                                                     List<Workspace> workspaces, List<Object> events) {
        SqlSessionTemplate session = H2TestDatabase.sqlSession(database.sessionFactory(
                TurnUsageReconcileMapper.class, TokenUsageLedgerMapper.class, TokenUsageSummaryMapper.class));
        ApplicationEventPublisher publisher = events::add;
        return new TokenUsageStatsServiceImpl(
                new TokenUsageReconcileRepositoryImpl(session.getMapper(TurnUsageReconcileMapper.class)),
                new TokenUsageLedgerRepositoryImpl(session.getMapper(TokenUsageLedgerMapper.class)),
                new TokenUsageSummaryRepositoryImpl(session.getMapper(TokenUsageSummaryMapper.class)),
                userConfigs(config),
                workspaceRepository(workspaces),
                new ManagedAsyncExecutor(),
                noTransactionManager(),
                publisher);
    }

    private static UserConfigRepository userConfigs(UserConfig config) {
        UserConfigRepository repository = mock(UserConfigRepository.class);
        when(repository.findSingleton()).thenReturn(Optional.ofNullable(config));
        return repository;
    }

    private static WorkspaceRepository workspaceRepository(List<Workspace> workspaces) {
        WorkspaceRepository repository = mock(WorkspaceRepository.class);
        when(repository.findAll()).thenReturn(workspaces);
        return repository;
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
