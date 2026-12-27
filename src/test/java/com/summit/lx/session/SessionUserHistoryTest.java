package com.summit.lx.session;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.ddd.application.vo.Result;
import com.summit.lx.session.application.convert.SessionMessageViewAssembler;
import com.summit.lx.session.application.service.SessionAggregateService;
import com.summit.lx.session.application.service.SessionUserHistoryService;
import com.summit.lx.session.domain.model.*;
import com.summit.lx.session.infrastructure.persistence.mapper.SessionMapper;
import com.summit.lx.session.infrastructure.persistence.mapper.SessionMessageMapper;
import com.summit.lx.session.infrastructure.persistence.po.SessionPO;
import com.summit.lx.session.infrastructure.persistence.repository.SessionMessageRepositoryImpl;
import com.summit.lx.session.infrastructure.persistence.repository.SessionRepositoryImpl;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.persistence.MyBatisTypeHandlers;
import com.summit.lx.shared.support.H2TestDatabase;
import com.summit.lx.shared.vo.SessionUserMessageItemVO;
import com.summit.lx.shared.vo.SessionUserMessagePageVO;
import com.summit.lx.toolcall.application.convert.ToolCallConverter;
import com.summit.lx.workflow.infrastructure.config.JsonConfig;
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
 * 会话内完整用户消息历史游标分页测试（基于真实 H2 + 复合索引）。
 */
class SessionUserHistoryTest {

    private H2TestDatabase database;
    private ObjectMapper objectMapper;
    private SessionMapper sessionMapper;
    private SessionMessageRepositoryImpl messageRepository;
    private SessionUserHistoryService historyService;

    @BeforeEach
    void setup() throws Exception {
        database = H2TestDatabase.create("SessionUserHistoryTest");
        objectMapper = new JsonConfig().objectMapper();
        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        MyBatisTypeHandlers.registerAll(configuration);
        configuration.addMapper(SessionMapper.class);
        configuration.addMapper(SessionMessageMapper.class);
        MybatisSqlSessionFactoryBean factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(database);
        factory.setConfiguration(configuration);
        SqlSessionTemplate sql = H2TestDatabase.sqlSession(factory.getObject());

        sessionMapper = sql.getMapper(SessionMapper.class);
        SessionMessageMapper messageMapper = sql.getMapper(SessionMessageMapper.class);
        SessionRepositoryImpl sessionRepository = new SessionRepositoryImpl(sessionMapper);
        messageRepository = new SessionMessageRepositoryImpl(messageMapper, sessionMapper, objectMapper);

        SessionAggregateService aggregate = new SessionAggregateService(
                sessionRepository, messageRepository, null, null, null, mock(ApplicationEventPublisher.class));
        SessionMessageViewAssembler viewAssembler = new SessionMessageViewAssembler(
                objectMapper, mock(ToolCallConverter.class));
        historyService = new SessionUserHistoryService(aggregate, messageRepository, viewAssembler);
    }

    @AfterEach
    void tearDown() {
        if (database != null) {
            database.shutdown();
        }
    }

    @Test
    @DisplayName("V74 复合索引存在；单会话仅返回 USER 消息，保留原大小写、附件、Schema、补充标记并支持游标翻页")
    void cursorPaginationReturnsCompleteUserMessagesWithMetadata() throws Exception {
        List<String> indexCols = database.queryColumn(
                "SELECT COLUMN_NAME FROM INFORMATION_SCHEMA.INDEX_COLUMNS"
                        + " WHERE UPPER(INDEX_NAME) = 'IDX_SESSION_MSG_SESSION_TYPE_ID'"
                        + " ORDER BY ORDINAL_POSITION");
        assertEquals(List.of("SESSION_ID", "TYPE", "ID"), indexCols);

        long sessionId = insertSession("主会话", SessionSource.USER);
        long otherSessionId = insertSession("其它会话", SessionSource.USER);

        // 写入 3 条 USER 消息（含附件/图片/Schema/补充/超长正文）与 2 条干扰消息（AI / 其它会话）
        MessageAttachment doc = new MessageAttachment("a1", "架构方案.pdf", "pdf", 1024L, 5);
        MessageAttachment img = new MessageAttachment("a2", "报错截图.png", "png", 2048L, null);
        messageRepository.appendAll(sessionId, sessionId, List.of(
                SessionMessage.builder()
                        .id(1001L).sessionId(sessionId).turnId(10L).type(SessionMessageType.USER)
                        .text(objectMapper.writeValueAsString(UserMessageEntity.from("排查 HttpClient 超时")))
                        .attachments(List.of(doc, img))
                        .inputSchemas(List.of(new SkillSchema("web-perf")))
                        .createTime(Instant.parse("2026-12-27T01:00:00Z"))
                        .build(),
                SessionMessage.builder()
                        .id(1002L).sessionId(sessionId).turnId(10L).type(SessionMessageType.AI)
                        .text(objectMapper.writeValueAsString(AiMessageEntity.builder().text("AI 回复不应出现").build()))
                        .createTime(Instant.parse("2026-12-27T01:00:05Z"))
                        .build(),
                SessionMessage.builder()
                        .id(1003L).sessionId(sessionId).turnId(10L).type(SessionMessageType.USER)
                        .resumeRequestId("req-supp-1234567890")
                        .text(objectMapper.writeValueAsString(UserMessageEntity.from("补充说明：只看连接池参数")))
                        .createTime(Instant.parse("2026-12-27T01:01:00Z"))
                        .build(),
                SessionMessage.builder()
                        .id(1004L).sessionId(sessionId).turnId(11L).type(SessionMessageType.USER)
                        .text(objectMapper.writeValueAsString(UserMessageEntity.from("A".repeat(600))))
                        .createTime(Instant.parse("2026-12-27T01:02:00Z"))
                        .build()
        ));
        messageRepository.appendAll(otherSessionId, otherSessionId, List.of(
                SessionMessage.builder()
                        .id(2001L).sessionId(otherSessionId).turnId(20L).type(SessionMessageType.USER)
                        .text(objectMapper.writeValueAsString(UserMessageEntity.from("其它会话提问")))
                        .createTime(Instant.now())
                        .build()
        ));

        // 第 1 页（size = 2）：返回 1004（超长截断）、1003（补充消息）
        Result<SessionUserMessagePageVO> p1Res = historyService.page(sessionId, null, 2);
        SessionUserMessagePageVO p1 = p1Res.getData();
        assertEquals(3L, p1.getTotal());
        assertTrue(p1.isHasMore());
        assertEquals("1003", p1.getNextCursor());
        assertEquals(2, p1.getRecords().size());

        SessionUserMessageItemVO newest = p1.getRecords().get(0);
        assertEquals(1004L, newest.getMessageId());
        assertTrue(newest.isTruncated());
        assertEquals(500, newest.getText().length());

        SessionUserMessageItemVO supplement = p1.getRecords().get(1);
        assertEquals(1003L, supplement.getMessageId());
        assertTrue(supplement.isSupplement());
        assertEquals("补充说明：只看连接池参数", supplement.getText());

        // 第 2 页（cursor = 1003）：返回 1001（原大小写 + 1 图 + 1 文档 + skill Schema）
        SessionUserMessagePageVO p2 = historyService.page(sessionId, p1.getNextCursor(), 2).getData();
        assertEquals(3L, p2.getTotal());
        assertFalse(p2.isHasMore());
        assertNull(p2.getNextCursor());
        assertEquals(1, p2.getRecords().size());

        SessionUserMessageItemVO first = p2.getRecords().get(0);
        assertEquals(1001L, first.getMessageId());
        assertEquals("排查 HttpClient 超时", first.getText());
        assertFalse(first.isTruncated());
        assertEquals(1, first.getImageCount());
        assertEquals(1, first.getAttachmentCount());
        assertEquals(List.of("架构方案.pdf"), first.getAttachmentNames());
        assertEquals(List.of("skill"), first.getSchemaKinds());
        assertFalse(first.isSupplement());
    }

    @Test
    @DisplayName("侧栏会话同样支持查询；非法游标显式拒绝")
    void supportsSideSessionAndRejectsInvalidCursor() throws Exception {
        long sideId = insertSession("旁路会话", SessionSource.SIDE);
        messageRepository.appendAll(sideId, sideId, List.of(
                SessionMessage.builder()
                        .id(3001L).sessionId(sideId).turnId(30L).type(SessionMessageType.USER)
                        .text(objectMapper.writeValueAsString(UserMessageEntity.from("旁路里的提问")))
                        .createTime(Instant.now())
                        .build()
        ));

        SessionUserMessagePageVO page = historyService.page(sideId, null, 20).getData();
        assertEquals(1L, page.getTotal());
        assertEquals("旁路里的提问", page.getRecords().get(0).getText());

        assertThrows(ClientException.class, () -> historyService.page(sideId, "not-a-number", 20));
    }

    private long insertSession(String name, SessionSource source) {
        SessionPO po = SessionPO.builder()
                .rootSessionId(SessionPO.ROOT_SESSION_ID)
                .name(name)
                .source(source.name())
                .isPinned(false)
                .isRead(true)
                .build();
        sessionMapper.insert(po);
        return po.getId();
    }
}
