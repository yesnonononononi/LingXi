package com.summit.lx.session;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.ddd.application.vo.Result;
import com.summit.lx.agent.domain.repository.AgentRepository;
import com.summit.lx.execution.application.service.impl.ExecutionQueryServiceImpl;
import com.summit.lx.execution.infrastructure.persistence.mapper.ExecutionMapper;
import com.summit.lx.execution.infrastructure.repository.ExecutionRepositoryImpl;
import com.summit.lx.session.application.service.SessionAggregateService;
import com.summit.lx.session.application.service.SessionMessageQueryService;
import com.summit.lx.session.application.service.SessionSearchService;
import com.summit.lx.session.application.service.TurnViewService;
import com.summit.lx.session.application.service.impl.SessionServiceImpl;
import com.summit.lx.session.domain.model.SessionMessage;
import com.summit.lx.session.domain.model.SessionMessageType;
import com.summit.lx.session.domain.model.SessionSource;
import com.summit.lx.session.infrastructure.persistence.mapper.SessionMapper;
import com.summit.lx.session.infrastructure.persistence.mapper.SessionMessageMapper;
import com.summit.lx.session.infrastructure.persistence.mapper.SessionUserTextMapper;
import com.summit.lx.session.infrastructure.persistence.po.SessionPO;
import com.summit.lx.session.infrastructure.persistence.repository.SessionMessageRepositoryImpl;
import com.summit.lx.session.infrastructure.persistence.repository.SessionRepositoryImpl;
import com.summit.lx.session.infrastructure.persistence.repository.SessionUserTextBackfillRunner;
import com.summit.lx.session.infrastructure.persistence.repository.SessionUserTextRepositoryImpl;
import com.summit.lx.shared.persistence.MyBatisTypeHandlers;
import com.summit.lx.shared.support.H2TestDatabase;
import com.summit.lx.shared.vo.SessionSearchHitVO;
import com.summit.lx.team.application.service.TeamService;
import com.summit.lx.turn.application.convert.ChatTurnConverter;
import com.summit.lx.turn.application.service.ChatTurnService;
import com.summit.lx.workflow.infrastructure.config.JsonConfig;
import com.summit.lx.workspace.application.policy.WorkspaceDirResolver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.context.ApplicationEventPublisher;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/**
 * 侧栏会话搜索端到端仓储与服务测试：验证「标题 > 纯用户消息并集」优先级、噪音隔离、回滚删除同步与历史回填。
 */
class SessionSearchTest {
    private H2TestDatabase database;
    private ObjectMapper objectMapper;
    private SessionMapper sessionMapper;
    private SessionMessageMapper messageMapper;
    private SessionUserTextMapper userTextMapper;
    private SessionMessageRepositoryImpl messageRepository;
    private SessionSearchService searchService;
    private SessionUserTextBackfillRunner backfillRunner;

    @BeforeEach
    void setup() throws Exception {
        database = H2TestDatabase.create("SessionSearchTest");
        objectMapper = new JsonConfig().objectMapper();
        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        MyBatisTypeHandlers.registerAll(configuration);
        configuration.addMapper(SessionMapper.class);
        configuration.addMapper(SessionMessageMapper.class);
        configuration.addMapper(SessionUserTextMapper.class);
        configuration.addMapper(ExecutionMapper.class);
        MybatisSqlSessionFactoryBean factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(database);
        factory.setConfiguration(configuration);
        SqlSessionTemplate sql = H2TestDatabase.sqlSession(factory.getObject());

        sessionMapper = sql.getMapper(SessionMapper.class);
        messageMapper = sql.getMapper(SessionMessageMapper.class);
        userTextMapper = sql.getMapper(SessionUserTextMapper.class);
        ExecutionMapper executionMapper = sql.getMapper(ExecutionMapper.class);

        SessionRepositoryImpl sessionRepository = new SessionRepositoryImpl(sessionMapper);
        messageRepository = new SessionMessageRepositoryImpl(messageMapper, sessionMapper, objectMapper);
        messageRepository.setUserTextMapper(userTextMapper);

        SessionAggregateService aggregate = new SessionAggregateService(sessionRepository, null, null, null, null,
                mock(ApplicationEventPublisher.class));
        SessionServiceImpl sessionService = new SessionServiceImpl(aggregate, sessionRepository,
                mock(SessionMessageQueryService.class),
                new ExecutionQueryServiceImpl(new ExecutionRepositoryImpl(executionMapper)),
                mock(TeamService.class), mock(AgentRepository.class), mock(ChatTurnService.class),
                new ChatTurnConverter(), mock(TurnViewService.class),
                mock(com.summit.lx.session.application.service.SessionExternalAgentResolver.class));

        searchService = new SessionSearchService(
                sessionRepository,
                new SessionUserTextRepositoryImpl(userTextMapper),
                sessionService);
        backfillRunner = new SessionUserTextBackfillRunner(userTextMapper, objectMapper);
    }

    @AfterEach
    void tearDown() {
        if (database != null) {
            database.shutdown();
        }
    }

    @Test
    @DisplayName("标题命中优先于纯用户消息命中；同会话多处命中按最新在前返回消息 ID")
    void titlePriorityOverMessageUnionAndMultipleMatchesNewestFirst() throws Exception {
        long titleOnlyId = insertRootSession("登录鉴权方案", SessionSource.USER, null);
        long titleAndMsgId = insertRootSession("排查登录超时", SessionSource.USER, null);
        long msgOnlyId = insertRootSession("日常开发记录", SessionSource.USER, null);

        appendUser(titleAndMsgId, 1001L, 10L, "线上登录接口偶尔超时");
        appendUser(msgOnlyId, 2001L, 20L, "帮我看下登录 token 刷新逻辑");
        appendUser(msgOnlyId, 2002L, 21L, "中间这条无关");
        appendUser(msgOnlyId, 2003L, 22L, "再次确认登录过期时间");

        Result<List<SessionSearchHitVO>> res = searchService.search("登录", 50);
        assertEquals(Result.success().getCode(), res.getCode());
        List<SessionSearchHitVO> hits = res.getData();
        assertEquals(3, hits.size());

        // 前两条为标题命中，第三条为仅消息命中
        assertEquals(SessionSearchHitVO.MATCH_TITLE, hits.get(0).getMatchType());
        assertEquals(SessionSearchHitVO.MATCH_TITLE, hits.get(1).getMatchType());
        assertEquals(SessionSearchHitVO.MATCH_MESSAGE, hits.get(2).getMatchType());
        assertEquals(msgOnlyId, hits.get(2).getSession().getId());
        assertEquals(List.of("2003", "2001"), hits.get(2).getMatchedMessageIds());

        // 同时命中标题和消息的会话，也应携带匹配消息 ID 以便点击定位
        SessionSearchHitVO both = hits.stream()
                .filter(h -> h.getSession().getId().equals(titleAndMsgId))
                .findFirst().orElseThrow();
        assertEquals(List.of("1001"), both.getMatchedMessageIds());

        // 仅标题命中的会话，消息 ID 列表为空
        SessionSearchHitVO titleOnly = hits.stream()
                .filter(h -> h.getSession().getId().equals(titleOnlyId))
                .findFirst().orElseThrow();
        assertTrue(titleOnly.getMatchedMessageIds().isEmpty());
    }

    @Test
    @DisplayName("排除 JSON 字段名假阳性、AI 回复、子会话、定时任务、侧栏与草稿会话")
    void excludesNoiseAndHiddenSessions() throws Exception {
        long rootId = insertRootSession("普通会话", SessionSource.USER, null);
        long scheduledId = insertRootSession("定时巡检", SessionSource.SCHEDULED, null);
        long sideId = insertRootSession("旁路提问", SessionSource.SIDE, null);
        long draftId = insertRootSession("草稿占位", SessionSource.USER, WorkspaceDirResolver.draftKeyForCwd(null));
        long subId = insertSubSession(rootId, "子代理任务");

        appendUser(rootId, 3001L, 30L, "请帮我优化索引");
        appendAi(rootId, 3002L, 30L, "包含关键字 secretKeyword 的 AI 回复");
        appendUser(scheduledId, 3003L, 31L, "包含 secretKeyword 的定时任务");
        appendUser(sideId, 3004L, 32L, "包含 secretKeyword 的侧栏对话");
        appendUser(draftId, 3005L, 33L, "包含 secretKeyword 的草稿");
        messageRepository.appendAll(subId, rootId, List.of(SessionMessage.builder()
                .id(3006L).sessionId(subId).turnId(34L).type(SessionMessageType.USER)
                .text(objectMapper.writeValueAsString(UserMessageEntity.from("包含 secretKeyword 的子代理委派")))
                .createTime(Instant.now()).build()));

        // AI/隐藏会话/子会话均不应被搜到
        assertTrue(searchService.search("secretKeyword", 50).getData().isEmpty());
        // 搜索 UserMessageEntity JSON 外壳字段名不应假阳性命中
        assertTrue(searchService.search("contents", 50).getData().isEmpty());
        assertTrue(searchService.search("text", 50).getData().isEmpty());
    }

    @Test
    @DisplayName("LIKE 通配符转义与大小写不敏感；重发回滚与删除会话同步清理投影")
    void wildcardEscapeAndRollbackDeleteSync() throws Exception {
        long sessionId = insertRootSession("测试会话", SessionSource.USER, null);
        appendUser(sessionId, 4001L, 40L, "进度已达 100% 且字段为 user_id");
        appendUser(sessionId, 4002L, 41L, "纯普通文本 1000 userXid");
        appendUser(sessionId, 4003L, 42L, "将被回滚掉的关键词 AlphaToken");

        // 通配符转义：100% 不应匹配 1000，user_id 不应匹配 userXid
        List<SessionSearchHitVO> pctHits = searchService.search("100%", 50).getData();
        assertEquals(1, pctHits.size());
        assertEquals(List.of("4001"), pctHits.get(0).getMatchedMessageIds());

        List<SessionSearchHitVO> underHits = searchService.search("USER_ID", 50).getData();
        assertEquals(1, underHits.size());
        assertEquals(List.of("4001"), underHits.get(0).getMatchedMessageIds());

        // 重发回滚第 42 轮：4003 应从检索投影中同步移除
        assertEquals(1, searchService.search("alphatoken", 50).getData().size());
        messageRepository.deleteFromTurn(sessionId, 42L);
        assertTrue(searchService.search("alphatoken", 50).getData().isEmpty());

        // 删除会话消息：4001 也应一并移除
        messageRepository.deleteBySessionId(sessionId);
        assertTrue(searchService.search("100%", 50).getData().isEmpty());
    }

    @Test
    @DisplayName("存量历史库启动回填：仅回填主列表可见根会话的纯用户消息")
    void backfillPopulatesLegacyRootUserMessagesOnly() throws Exception {
        long rootId = insertRootSession("旧会话", SessionSource.USER, null);
        long sideId = insertRootSession("旧侧栏", SessionSource.SIDE, null);

        // 模拟历史旧库：直接绕过投影写入 session_message
        SessionMessageRepositoryImpl legacyRepo = new SessionMessageRepositoryImpl(
                messageMapper, sessionMapper, objectMapper);
        legacyRepo.appendAll(rootId, rootId, List.of(SessionMessage.builder()
                .id(5001L).sessionId(rootId).turnId(50L).type(SessionMessageType.USER)
                .text(objectMapper.writeValueAsString(UserMessageEntity.from("历史老问题 LegacyKeyword")))
                .createTime(Instant.now()).build()));
        legacyRepo.appendAll(sideId, sideId, List.of(SessionMessage.builder()
                .id(5002L).sessionId(sideId).turnId(51L).type(SessionMessageType.USER)
                .text(objectMapper.writeValueAsString(UserMessageEntity.from("侧栏老问题 LegacyKeyword")))
                .createTime(Instant.now()).build()));

        assertEquals(0L, userTextMapper.countAll());
        int backfilled = backfillRunner.backfillIfEmpty();
        assertEquals(1, backfilled);

        List<SessionSearchHitVO> hits = searchService.search("legacykeyword", 50).getData();
        assertEquals(1, hits.size());
        assertEquals(rootId, hits.get(0).getSession().getId());
        assertEquals(List.of("5001"), hits.get(0).getMatchedMessageIds());

        // 表非空时再次执行直接跳过
        assertEquals(0, backfillRunner.backfillIfEmpty());
    }

    private long insertRootSession(String name, SessionSource source, String draftKey) {
        SessionPO po = SessionPO.builder()
                .rootSessionId(SessionPO.ROOT_SESSION_ID)
                .name(name)
                .source(source.name())
                .draftKey(draftKey)
                .isPinned(false)
                .isRead(true)
                .build();
        sessionMapper.insert(po);
        return po.getId();
    }

    private long insertSubSession(long rootId, String name) {
        SessionPO po = SessionPO.builder()
                .rootSessionId(rootId)
                .name(name)
                .source(SessionSource.USER.name())
                .isPinned(false)
                .isRead(true)
                .build();
        sessionMapper.insert(po);
        return po.getId();
    }

    private void appendUser(long sessionId, long messageId, long turnId, String text) throws Exception {
        messageRepository.appendAll(sessionId, sessionId, List.of(SessionMessage.builder()
                .id(messageId).sessionId(sessionId).turnId(turnId).type(SessionMessageType.USER)
                .text(objectMapper.writeValueAsString(UserMessageEntity.from(text)))
                .createTime(Instant.now()).build()));
    }

    private void appendAi(long sessionId, long messageId, long turnId, String text) throws Exception {
        messageRepository.appendAll(sessionId, sessionId, List.of(SessionMessage.builder()
                .id(messageId).sessionId(sessionId).turnId(turnId).type(SessionMessageType.AI)
                .text(objectMapper.writeValueAsString(AiMessageEntity.builder().text(text).build()))
                .createTime(Instant.now()).build()));
    }
}
