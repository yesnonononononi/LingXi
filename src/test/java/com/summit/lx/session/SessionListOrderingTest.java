package com.summit.lx.session;

import cn.hutool.core.util.IdUtil;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.summit.lx.agent.domain.repository.AgentRepository;
import com.summit.lx.execution.ExecutionStatusCodes;
import com.summit.lx.execution.application.service.impl.ExecutionQueryServiceImpl;
import com.summit.lx.execution.infrastructure.persistence.mapper.ExecutionMapper;
import com.summit.lx.execution.infrastructure.persistence.po.ExecutionPO;
import com.summit.lx.execution.infrastructure.repository.ExecutionRepositoryImpl;
import com.summit.lx.session.api.controller.SessionController;
import com.summit.lx.session.application.service.*;
import com.summit.lx.session.application.service.impl.SessionServiceImpl;
import com.summit.lx.session.domain.model.SessionMessage;
import com.summit.lx.session.domain.model.SessionMessageType;
import com.summit.lx.session.infrastructure.persistence.mapper.SessionMapper;
import com.summit.lx.session.infrastructure.persistence.mapper.SessionMessageMapper;
import com.summit.lx.session.infrastructure.persistence.po.SessionPO;
import com.summit.lx.session.infrastructure.persistence.repository.SessionMessageRepositoryImpl;
import com.summit.lx.session.infrastructure.persistence.repository.SessionRepositoryImpl;
import com.summit.lx.shared.persistence.MyBatisTypeHandlers;
import com.summit.lx.shared.support.H2TestDatabase;
import com.summit.lx.shared.vo.SessionVO;
import com.summit.lx.team.application.service.TeamService;
import com.summit.lx.turn.application.convert.ChatTurnConverter;
import com.summit.lx.turn.application.service.ChatTurnService;
import com.summit.lx.workflow.infrastructure.config.JsonConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class SessionListOrderingTest {
    private H2TestDatabase database;
    private SessionMapper sessions;
    private ExecutionMapper executions;
    private SessionRepositoryImpl repository;
    private SessionMessageRepositoryImpl messages;
    private SessionServiceImpl service;
    private MockMvc mvc;

    @BeforeEach
    void setup() throws Exception {
        database = H2TestDatabase.create("SessionListOrderingTest");
        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        MyBatisTypeHandlers.registerAll(configuration);
        configuration.addMapper(SessionMapper.class);
        configuration.addMapper(SessionMessageMapper.class);
        configuration.addMapper(ExecutionMapper.class);
        MybatisSqlSessionFactoryBean factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(database);
        factory.setConfiguration(configuration);
        SqlSessionTemplate sql = H2TestDatabase.sqlSession(factory.getObject());
        sessions = sql.getMapper(SessionMapper.class);
        executions = sql.getMapper(ExecutionMapper.class);
        repository = new SessionRepositoryImpl(sessions);
        messages = new SessionMessageRepositoryImpl(sql.getMapper(SessionMessageMapper.class), sessions);
        SessionAggregateService aggregate = new SessionAggregateService(repository, null, null, null, null,
                mock(ApplicationEventPublisher.class));
        service = new SessionServiceImpl(aggregate, repository,
                mock(SessionMessageQueryService.class), new ExecutionQueryServiceImpl(new ExecutionRepositoryImpl(executions)),
                mock(TeamService.class), mock(AgentRepository.class), mock(ChatTurnService.class),
                new ChatTurnConverter(), mock(TurnViewService.class),
                mock(com.summit.lx.session.application.service.SessionExternalAgentResolver.class));
        mvc = MockMvcBuilders.standaloneSetup(new SessionController(service, mock(SessionBootstrapService.class),
                        mock(SessionDraftService.class), mock(SessionAttachmentService.class)))
                .setMessageConverters(new MappingJackson2HttpMessageConverter(new JsonConfig().objectMapper())).build();
    }

    @AfterEach
    void shutdown() { database.shutdown(); }

    @Test
    void runningSessionsReachTheFirstPageBeforeNewerIdleSessions() throws Exception {
        insertSession(90L, 0L, 9);
        insertSession(80L, 0L, 8);
        insertSession(10L, 0L, 1);
        insertSession(20L, 0L, 2);
        insertSession(99L, 10L, 10);
        insertExecution(101L, 10L, ExecutionStatusCodes.RUNNING);
        insertExecution(201L, 20L, ExecutionStatusCodes.CREATED);
        insertExecution(991L, 99L, ExecutionStatusCodes.RUNNING);

        mvc.perform(get("/session/list").param("page", "1").param("pageSize", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value("4"))
                .andExpect(jsonPath("$.data.records[0].id").value("20"))
                .andExpect(jsonPath("$.data.records[0].runStatus").value("RUNNING"));
        assertEquals(List.of(10L), loadIds(2, 1));
        assertEquals(List.of(90L, 80L), loadIds(2, 2));
    }

    @Test
    void lastActivityTimeDescendingAndThenIdKeepPaginationStable() {
        insertSession(50L, 0L, 2);
        insertSession(1L, 0L, 3);
        insertSession(2L, 0L, 3);

        assertEquals(List.of(2L, 1L, 50L), loadIds(1, 10));
        assertEquals(List.of(2L), loadIds(1, 1));
        assertEquals(List.of(1L), loadIds(2, 1));
        assertEquals(List.of(50L), loadIds(3, 1));
    }

    @Test
    void sortingUsesTheSameLatestActiveStateAsTheDisplayedStatus() {
        insertSession(10L, 0L, 1);
        insertSession(20L, 0L, 3);
        insertSession(30L, 0L, 2);
        insertSession(40L, 0L, 4);
        insertExecution(100L, 10L, ExecutionStatusCodes.RUNNING);
        insertExecution(101L, 10L, ExecutionStatusCodes.SUSPENDED);
        insertExecution(200L, 20L, ExecutionStatusCodes.SUSPENDED);
        insertExecution(201L, 20L, ExecutionStatusCodes.CREATED);
        insertExecution(299L, 30L, ExecutionStatusCodes.RUNNING);
        insertExecution(300L, 30L, ExecutionStatusCodes.COMPLETED);
        insertExecution(400L, 40L, ExecutionStatusCodes.FAILED);

        List<SessionVO> records = service.list(1, 10, null).getData().getRecords().stream().toList();
        assertEquals(List.of(20L, 30L, 40L, 10L), records.stream().map(SessionVO::getId).toList());
        assertEquals(List.of("RUNNING", "RUNNING", "IDLE", "SUSPENDED"),
                records.stream().map(SessionVO::getRunStatus).toList());
    }

    @Test
    @DisplayName("子会话在跑，父会话上浮：侧栏给父会话打运行标记，排序就必须认这条判据")
    void runningSubSessionLiftsItsRootEvenWhenTheRootItselfIsIdle() {
        insertSession(10L, 0L, 1);
        insertSession(20L, 0L, 5);
        insertSession(99L, 10L, 1);
        insertExecution(991L, 99L, ExecutionStatusCodes.RUNNING);

        assertEquals(List.of(10L, 20L), loadIds(1, 10));
    }

    @Test
    @DisplayName("子会话最新非终态是挂起时不上浮：运行标记只认 RUNNING，挂起显示成等待")
    void suspendedSubSessionDoesNotLiftItsRoot() {
        insertSession(10L, 0L, 1);
        insertSession(20L, 0L, 5);
        insertSession(99L, 10L, 1);
        insertExecution(991L, 99L, ExecutionStatusCodes.RUNNING);
        insertExecution(992L, 99L, ExecutionStatusCodes.SUSPENDED);

        assertEquals(List.of(20L, 10L), loadIds(1, 10));
    }

    @Test
    void completionReturnsTheSessionToItsActivityTimePosition() {
        insertSession(10L, 0L, 1);
        insertSession(20L, 0L, 2);
        insertExecution(101L, 10L, ExecutionStatusCodes.RUNNING);
        assertEquals(List.of(10L, 20L), loadIds(1, 10));

        ExecutionPO completed = new ExecutionPO();
        completed.setId(101L);
        completed.setStatus(ExecutionStatusCodes.COMPLETED);
        executions.updateById(completed);
        assertEquals(List.of(20L, 10L), loadIds(1, 10));
    }

    @Test
    @DisplayName("置顶压过进行中：pin 的会话即使最旧也排第一（pin 是显式意图，运行态只是瞬时）")
    void pinnedSessionLeadsEvenWhenItIsTheOldestOne() {
        insertSession(10L, 0L, 1);
        insertSession(20L, 0L, 5);
        insertExecution(201L, 10L, ExecutionStatusCodes.RUNNING);
        assertEquals(List.of(10L, 20L), loadIds(1, 10));

        pin(20L);
        // 20 既没有运行中的执行、last_activity_time 又更晚，唯一能把它顶上来的就是置顶。
        assertEquals(List.of(20L, 10L), loadIds(1, 10));

        insertExecution(202L, 10L, ExecutionStatusCodes.CREATED);
        assertEquals(List.of(20L, 10L), loadIds(1, 10), "进行中不得压过置顶");
    }

    @Test
    @DisplayName("置顶参与全局排序：offset 分页不重不漏，两页并集等于总数")
    void pinnedPaginationNeitherDuplicatesNorSkips() {
        insertSession(10L, 0L, 1);
        insertSession(20L, 0L, 2);
        insertSession(30L, 0L, 3);
        pin(10L);

        List<Long> first = loadIds(1, 2);
        List<Long> second = loadIds(2, 2);
        assertEquals(List.of(10L, 30L), first);
        assertEquals(List.of(20L), second);

        Set<Long> union = new LinkedHashSet<>(first);
        union.addAll(second);
        assertEquals(3, union.size(), "同一会话不得出现在两页里");
        assertEquals(union.size(), service.list(1, 10, null).getData().getTotal().intValue());
    }

    /**
     * 把会话置顶。
     *
     * <p>排序键是 {@code last_activity_time}，置顶根本不碰它（只有消息落库推进它），
     * 所以这里只需翻转 {@code is_pinned}：删掉 SQL 里的置顶排序项，用例照样会红。</p>
     */
    private void pin(long sessionId) {
        sessions.update(null, Wrappers.<SessionPO>lambdaUpdate()
                .eq(SessionPO::getId, sessionId)
                .set(SessionPO::getIsPinned, true));
    }

    private List<Long> loadIds(int page, int size) {
        return service.list(page, size, null).getData().getRecords().stream().map(SessionVO::getId).toList();
    }

    /**
     * 插入一条排序夹具。
     *
     * <p>{@code update_time} 故意写死成与创建时间相同、互无先后：排序键就得是
     * {@code last_activity_time}，把它换回 {@code update_time} 时这些用例会成批变红。</p>
     */
    private void insertSession(long id, long rootId, int activityDay) {
        Instant createdAt = Instant.parse("2026-10-01T00:00:00Z");
        sessions.insert(SessionPO.builder().id(id).name("排序测试").rootSessionId(rootId)
                .createTime(createdAt).updateTime(createdAt)
                .lastActivityTime(createdAt.plusSeconds(activityDay * 86400L)).build());
    }

    @Test
    @DisplayName("最后活动时间只随消息落库推进：点开未读、改名都不会把旧会话顶回最前")
    void lastActivityTimeAdvancesOnlyWithMessageAppend() {
        insertSession(10L, 0L, 1);
        insertSession(20L, 0L, 5);
        // 夹具摆成相对当下：10 更旧且未读（未读才能被 markReadIfUnread 命中）。
        Instant longAgo = Instant.now().minusSeconds(5 * 86400L).truncatedTo(ChronoUnit.SECONDS);
        sessions.update(null, Wrappers.<SessionPO>lambdaUpdate().eq(SessionPO::getId, 10L)
                .set(SessionPO::getIsRead, false).set(SessionPO::getLastActivityTime, longAgo));
        sessions.update(null, Wrappers.<SessionPO>lambdaUpdate().eq(SessionPO::getId, 20L)
                .set(SessionPO::getLastActivityTime, Instant.now().minusSeconds(86400L)
                        .truncatedTo(ChronoUnit.SECONDS)));
        assertEquals(List.of(20L, 10L), loadIds(1, 10));

        // 点开未读：这一动作曾被显式写 update_time，把一条旧会话经直顶到列表最前。
        assertTrue(repository.markReadIfUnread(10L, null), "前置条件：翻转未读必须命中");
        assertEquals(longAgo, lastActivityOf(10L), "已读翻转不是会话活动，不得推进最后活动时间");
        assertEquals(List.of(20L, 10L), loadIds(1, 10), "点开旧会话不得改变列表位置");

        assertTrue(repository.renameAuto(10L, "改个名"));
        assertEquals(longAgo, lastActivityOf(10L), "改名不是会话活动，不得推进最后活动时间");
        assertEquals(List.of(20L, 10L), loadIds(1, 10), "改名不得改变列表位置");

        // 真正写进一条消息：它才是一次会话活动，位置跟着走。
        messages.appendAll(10L, 10L, List.of(SessionMessage.builder()
                .id(IdUtil.getSnowflakeNextId()).turnId(1L).type(SessionMessageType.USER)
                .text("{\"text\":\"补一句\"}").createTime(Instant.now()).build()));
        assertTrue(lastActivityOf(10L).isAfter(longAgo), "消息落库必须把最后活动时间推到现在");
        assertEquals(List.of(10L, 20L), loadIds(1, 10), "列表位置跟着最后活动时间走");
    }

    private Instant lastActivityOf(long sessionId) {
        return repository.findById(sessionId).orElseThrow().getLastActivityTime();
    }

    private void insertExecution(long id, long sessionId, int status) {
        ExecutionPO row = new ExecutionPO();
        row.setId(id);
        row.setSessionId(sessionId);
        row.setStatus(status);
        executions.insert(row);
    }
}
