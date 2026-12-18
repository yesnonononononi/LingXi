package com.summit.dp.session;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.summit.dp.session.application.port.SessionExecutionGuard;
import com.summit.dp.session.application.service.SessionAggregateService;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.model.SessionExecutionBinding;
import com.summit.dp.session.domain.repo.MessageRepository;
import com.summit.dp.session.infrastructure.persistence.mapper.SessionMapper;
import com.summit.dp.session.infrastructure.persistence.po.SessionPO;
import com.summit.dp.session.infrastructure.persistence.repository.SessionRepositoryImpl;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.persistence.MyBatisTypeHandlers;
import com.summit.dp.shared.support.H2TestDatabase;
import com.summit.dp.turn.domain.model.SubmitMode;
import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.context.ApplicationEventPublisher;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * 执行绑定的唯一写入口：锁定闸门、{@code submit_mode} 不锁、清空列真的落成 NULL、列默认值。
 *
 * <p>三类判据都在库里验：闸门拒了却已经改了字段、或者「清空绑定」被 MyBatis-Plus 的
 * 非空策略跳过（库里还是旧值，界面却显示已清空），都只有查回真实行才看得出来。</p>
 */
class SessionExecutionBindingGuardTest {

    private static final long SESSION_ID = 10L;
    private static final long TEAM_ID = 3L;
    private static final long AGENT_ID = 7L;

    private H2TestDatabase database;
    private SessionMapper mapper;
    private SessionRepositoryImpl repository;
    private SessionExecutionGuard guard;
    private SessionAggregateService aggregate;

    @BeforeEach
    void setup() throws Exception {
        database = H2TestDatabase.create("SessionExecutionBindingGuardTest");
        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        MyBatisTypeHandlers.registerAll(configuration);
        configuration.addMapper(SessionMapper.class);
        MybatisSqlSessionFactoryBean factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(database);
        factory.setConfiguration(configuration);
        SqlSessionTemplate sql = H2TestDatabase.sqlSession(factory.getObject());
        mapper = sql.getMapper(SessionMapper.class);

        repository = new SessionRepositoryImpl(mapper);
        guard = mock(SessionExecutionGuard.class);
        aggregate = new SessionAggregateService(repository, mock(MessageRepository.class), null, guard, null,
                mock(ApplicationEventPublisher.class));
        insertBareSession(SESSION_ID);
    }

    @AfterEach
    void shutdown() {
        database.shutdown();
    }

    @Test
    @DisplayName("本轮执行未结束：改三字段被判拒，库里仍是原值")
    void rejectsRebindWhileExecutionIsUnfinished() {
        doThrow(new ClientException("本轮执行尚未结束，请先结束这一轮再更改执行设置"))
                .when(guard).requireNoUnfinishedExecution(anyList(), anyString());
        Session session = repository.findById(SESSION_ID).orElseThrow();

        assertThrows(ClientException.class, () -> aggregate.rebindExecutionBinding(session,
                new SessionExecutionBinding(TEAM_ID, AGENT_ID, AgentPermissionMode.FULL_ACCESS)));

        SessionPO stored = mapper.selectById(SESSION_ID);
        assertNull(stored.getTeamId(), "被拒时不得改动原绑定");
        assertNull(stored.getExecutorAgentId());
        assertEquals(AgentPermissionMode.APPROVAL_REQUIRED.name(), stored.getPermissionMode());
    }

    @Test
    @DisplayName("闸门放行：三字段整笔写入并落库")
    void writesBindingWhenGuardAllows() {
        Session session = repository.findById(SESSION_ID).orElseThrow();

        aggregate.rebindExecutionBinding(session,
                new SessionExecutionBinding(TEAM_ID, AGENT_ID, AgentPermissionMode.DELEGATED_APPROVAL));

        verify(guard).requireNoUnfinishedExecution(eq(List.of(SESSION_ID)), anyString());
        SessionPO stored = mapper.selectById(SESSION_ID);
        assertEquals(Long.valueOf(TEAM_ID), stored.getTeamId());
        assertEquals(Long.valueOf(AGENT_ID), stored.getExecutorAgentId());
        assertEquals(AgentPermissionMode.DELEGATED_APPROVAL.name(), stored.getPermissionMode());
    }

    @Test
    @DisplayName("重复选中同一个值：直接返回，不惊动闸门（运行中也不报错）")
    void sameBindingIsIdempotent() {
        Session session = repository.findById(SESSION_ID).orElseThrow();

        aggregate.rebindExecutionBinding(session, SessionExecutionBinding.empty());

        verifyNoInteractions(guard);
    }

    @Test
    @DisplayName("清空单 Agent：库里真的变 NULL（非空更新策略会让清空静默失效）")
    void clearingExecutorAgentLandsNullInDatabase() {
        Session session = repository.findById(SESSION_ID).orElseThrow();
        aggregate.rebindExecutionBinding(session,
                new SessionExecutionBinding(TEAM_ID, AGENT_ID, AgentPermissionMode.DELEGATED_APPROVAL));

        Session bound = repository.findById(SESSION_ID).orElseThrow();
        aggregate.rebindExecutionBinding(bound, new SessionExecutionBinding(null, null, AgentPermissionMode.DEFAULT));

        SessionPO cleared = mapper.selectById(SESSION_ID);
        assertNull(cleared.getTeamId(), "解绑团队必须真的写回 NULL");
        assertNull(cleared.getExecutorAgentId(), "清空单 Agent 必须真的写回 NULL");
        assertEquals(AgentPermissionMode.APPROVAL_REQUIRED.name(), cleared.getPermissionMode());
    }

    @Test
    @DisplayName("切换发送意图：运行中照样放行（不与执行绑定共用闸门）")
    void submitModeIsNotLocked() {
        doThrow(new ClientException("本轮执行尚未结束"))
                .when(guard).requireNoUnfinishedExecution(anyList(), anyString());
        Session session = repository.findById(SESSION_ID).orElseThrow();

        aggregate.changeSubmitMode(session, SubmitMode.PLAN);

        verifyNoInteractions(guard);
        assertEquals(SubmitMode.PLAN.name(), mapper.selectById(SESSION_ID).getSubmitMode());
    }

    @Test
    @DisplayName("V61 列默认值：新行不写绑定即落在默认档位与默认意图")
    void newRowFallsBackToColumnDefaults() {
        long freshId = 11L;
        insertBareSession(freshId);

        SessionPO stored = mapper.selectById(freshId);
        assertNull(stored.getExecutorAgentId(), "无 Agent 会话合法的存法是 NULL");
        assertEquals(AgentPermissionMode.DEFAULT.name(), stored.getPermissionMode());
        assertEquals(SubmitMode.AUTO.name(), stored.getSubmitMode());
    }

    @Test
    @DisplayName("领域校验：只读审阅不可作为会话档位写入")
    void nonSelectableModeIsRejectedByDomain() {
        Session session = repository.findById(SESSION_ID).orElseThrow();

        assertThrows(ClientException.class, () -> session.changeExecutionBinding(
                new SessionExecutionBinding(null, null, AgentPermissionMode.READ_ONLY_REVIEW)));
        assertEquals(AgentPermissionMode.DEFAULT, session.getPermissionMode(), "被拒时不得改动已存档位");
    }

    /** 只写必填列（权限档位与发送意图留给列默认值）：模拟 V61 补列后的存量行。 */
    private void insertBareSession(long id) {
        Instant createdAt = Instant.parse("2026-10-01T00:00:00Z");
        mapper.insert(SessionPO.builder().id(id).name("执行绑定测试").rootSessionId(0L)
                .createTime(createdAt).lastActivityTime(createdAt).build());
    }
}
