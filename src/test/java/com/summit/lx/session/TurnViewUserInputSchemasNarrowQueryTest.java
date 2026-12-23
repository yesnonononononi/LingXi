package com.summit.lx.session;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.lx.session.application.convert.ToolBlockStatusResolver;
import com.summit.lx.session.application.convert.TurnViewAssembler;
import com.summit.lx.session.domain.model.ImageReviewSchema;
import com.summit.lx.session.domain.model.SessionMessage;
import com.summit.lx.session.domain.model.SessionMessageType;
import com.summit.lx.session.infrastructure.persistence.mapper.SessionMapper;
import com.summit.lx.session.infrastructure.persistence.mapper.SessionMessageMapper;
import com.summit.lx.session.infrastructure.persistence.repository.SessionMessageRepositoryImpl;
import com.summit.lx.shared.support.H2TestDatabase;
import com.summit.lx.shared.vo.ChatInputSchemaVO;
import com.summit.lx.shared.vo.ImageReviewSchemaVO;
import com.summit.lx.toolcall.application.convert.ToolCallConverter;
import com.summit.lx.workflow.infrastructure.config.JsonConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

/**
 * 单块推送路径（BLOCK_UPSERT）的 USER 行窄查询 → 轮次投影 Schema 的可下发不变式。
 *
 * <p>这条路走的不是整轮装载，而是 {@code findUserMessages} 的窄列查询；轮次投影
 * （{@code TurnViewVO.userInputSchemas}）就在这份结果上装配。窄列查询若漏了装配要用的列，
 * 装配器拿到的就是残缺行 —— 拼不出会话附件读取地址，甚至当场抛异常。</p>
 *
 * <p>本用例必须走真实 H2：要验的正是「窄查询到底取回了哪些列」，内存替身给不出这个事实。</p>
 */
class TurnViewUserInputSchemasNarrowQueryTest {

    private static final long SESSION = 730L;
    private static final long TURN = 5300L;

    private H2TestDatabase database;
    private SessionMessageRepositoryImpl messages;
    private TurnViewAssembler assembler;

    @BeforeEach
    void setup() {
        database = H2TestDatabase.create("TurnViewUserInputSchemasNarrowQueryTest");
        SqlSessionTemplate sql = H2TestDatabase.sqlSession(
                database.sessionFactory(SessionMessageMapper.class, SessionMapper.class));
        messages = new SessionMessageRepositoryImpl(sql.getMapper(SessionMessageMapper.class),
                sql.getMapper(SessionMapper.class), new JsonConfig().objectMapper());
        ObjectMapper json = new ObjectMapper();
        assembler = new TurnViewAssembler(json, new ToolBlockStatusResolver(new ToolCallConverter(json)));
    }

    @AfterEach
    void shutdown() {
        database.shutdown();
    }

    @Test
    @DisplayName("窄查询的 USER 行必须能装配出可下发的 Schema：不得抛异常，且 URL 用真实会话拼出")
    void narrowUserRowQueryYieldsResolvableSchemas() {
        ImageReviewSchema image = new ImageReviewSchema(
                new ImageReviewSchema.ImageRef(null, "a1b2c3", "panel.png"),
                List.of(new ImageReviewSchema.Item(new ImageReviewSchema.ImageRef(null, "d5e6f7", "crop.png"),
                        new ImageReviewSchema.NormalizedRect(0.1, 0.2, 0.3, 0.4), "图标缩小")));
        messages.save(SessionMessage.builder()
                .id(9401L).sessionId(SESSION).turnId(TURN)
                .type(SessionMessageType.USER).text("{\"text\":\"帮我改这两处\"}")
                .inputSchemas(List.of(image)).createTime(Instant.now()).build(), SESSION);

        List<SessionMessage> userRows = messages.findUserMessages(SESSION, TURN);

        List<ChatInputSchemaVO> schemas = assertDoesNotThrow(
                () -> assembler.resolveUserInputSchemas(TURN, userRows),
                "单块推送实时路径在每个工具块上都会走这里：窄查询的行残缺会当场抛异常，整条块推送断掉");
        ImageReviewSchemaVO imageVO = assertInstanceOf(ImageReviewSchemaVO.class, schemas.getFirst());
        assertEquals("/session/" + SESSION + "/attachments/a1b2c3", imageVO.primaryImage().url(),
                "读者要能据此下载评论图：会话标识必须是行自己所属的会话，不能是 null / 别的会话");
    }
}
