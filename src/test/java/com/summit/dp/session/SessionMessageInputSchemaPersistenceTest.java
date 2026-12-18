package com.summit.dp.session;

import com.summit.dp.session.domain.model.ChatInputSchema;
import com.summit.dp.session.domain.model.CodeReviewSchema;
import com.summit.dp.session.domain.model.ImageReviewSchema;
import com.summit.dp.session.domain.model.SessionMessage;
import com.summit.dp.session.domain.model.SessionMessageType;
import com.summit.dp.session.infrastructure.persistence.mapper.SessionMapper;
import com.summit.dp.session.infrastructure.persistence.mapper.SessionMessageMapper;
import com.summit.dp.session.infrastructure.persistence.repository.SessionMessageRepositoryImpl;
import com.summit.dp.shared.support.H2TestDatabase;
import com.summit.dp.workflow.infrastructure.config.JsonConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@code session_message.input_schemas} 列的持久化契约（设计第 7 章、第 10 章验收清单第 9 条）。
 *
 * <p>必须走真实 H2 文件库：要验的正是 CLOB 落盘形态、多态 {@code type} 判别字段的写出结果，
 * 以及旧数据（列为 {@code NULL}）与坏数据的降级 —— 内存替身在这三点上都只会给自己发合格证。</p>
 */
class SessionMessageInputSchemaPersistenceTest {

    private static final long SESSION = 700L;
    private static final long TURN = 11L;

    private H2TestDatabase database;
    private SessionMessageRepositoryImpl messages;

    private static CodeReviewSchema codeReview() {
        return new CodeReviewSchema("D:/Code/LingXi/src/ChatCommand.java",
                List.of(new CodeReviewSchema.Item(18, 18, List.of("public record ChatCommand("),
                        "这里补上 inputSchemas")));
    }

    private static ImageReviewSchema imageReview() {
        return new ImageReviewSchema(
                new ImageReviewSchema.ImageRef(null, "a1b2c3", "canvas.png"),
                List.of(new ImageReviewSchema.Item(new ImageReviewSchema.ImageRef(null, "d4e5f6", null),
                        new ImageReviewSchema.NormalizedRect(0.197, 0.244, 0.139, 0.223), "图标缩小")));
    }

    @BeforeEach
    void setup() {
        database = H2TestDatabase.create("SessionMessageInputSchemaPersistenceTest");
        SqlSessionTemplate sql = H2TestDatabase.sqlSession(
                database.sessionFactory(SessionMessageMapper.class, SessionMapper.class));
        messages = new SessionMessageRepositoryImpl(sql.getMapper(SessionMessageMapper.class),
                sql.getMapper(SessionMapper.class), new JsonConfig().objectMapper());
    }

    @AfterEach
    void shutdown() {
        database.shutdown();
    }

    @Test
    @DisplayName("代码评论与图片评论两种 Schema 往返不变，且每条 Schema 只写出一个 type 判别字段")
    void roundTripKeepsBothSchemaTypesAndWritesOneTypeFieldPerSchema() {
        CodeReviewSchema code = codeReview();
        ImageReviewSchema image = imageReview();
        long messageId = 9001L;

        saveUserMessage(messageId, List.of(code, image), "single");

        String json = rawColumn(messageId);
        assertNotNull(json, "有 Schema 的消息必须写出 CLOB");
        assertTrue(json.contains("\"type\":\"code_review\""), json);
        assertTrue(json.contains("\"type\":\"image_review\""), json);
        assertEquals(2, occurrences(json, "\"type\""),
                "每条 Schema 只应写出一个 type 判别字段（@JsonTypeInfo 与 type() 访问器不得各写一个）: " + json);

        SessionMessage loaded = messages.findById(messageId).orElseThrow();
        assertEquals(List.of(code, image), loaded.getInputSchemas(),
                "多态 type 必须能还原成同一对象（字段与顺序都不能变）；落库 JSON=" + json);
    }

    @Test
    @DisplayName("旧数据：列为 NULL 时读回空列表，不让整页历史读崩")
    void legacyNullColumnReadsBackAsEmptySchemas() {
        long messageId = 9101L;
        saveUserMessage(messageId, List.of(), "single");

        assertNull(rawColumn(messageId), "无 Schema 的消息写 NULL，与旧数据形态一致");
        assertTrue(messages.findById(messageId).orElseThrow().getInputSchemas().isEmpty());
        assertTrue(messages.findBySessionId(SESSION).stream()
                        .filter(message -> message.getId() == messageId)
                        .findFirst().orElseThrow().getInputSchemas().isEmpty(),
                "按会话读路径同样降级为空列表");
    }

    @Test
    @DisplayName("坏数据：非 JSON 与违反 Schema 约束的存量行都降级为空列表，不抛异常")
    void unreadableColumnDegradesToEmptySchemas() {
        long malformedId = 9201L;
        long violatingId = 9202L;
        saveUserMessage(malformedId, List.of(), "single");
        saveUserMessage(violatingId, List.of(), "single");

        database.execute("update session_message set input_schemas = 'not-json' where id = " + malformedId);
        database.execute("update session_message set input_schemas = "
                + "'[{\"type\":\"image_review\",\"primaryImage\":{\"attachmentId\":\"a1\"},\"items\":[]}]'"
                + " where id = " + violatingId);

        assertTrue(messages.findById(malformedId).orElseThrow().getInputSchemas().isEmpty(),
                "非 JSON 的旧值降级为空列表，消息本身不丢");
        assertTrue(messages.findById(violatingId).orElseThrow().getInputSchemas().isEmpty(),
                "违反 Schema 约束的旧值同样降级，不让一行脏数据拖垮整页历史");
    }

    @Test
    @DisplayName("批量追加（appendUser 走的生产落库路径）必须把 Schema 落到 input_schemas 列")
    void appendAllWritesInputSchemasColumn() {
        long messageId = 9301L;
        CodeReviewSchema code = codeReview();

        messages.appendAll(SESSION, SESSION, List.of(SessionMessage.builder()
                .id(messageId).sessionId(SESSION).turnId(TURN)
                .type(SessionMessageType.USER).text("原样正文")
                .inputSchemas(List.of(code))
                .createTime(Instant.now())
                .build()));

        assertNotNull(rawColumn(messageId),
                "批量 INSERT 漏写 input_schemas 列：用户消息的 Schema 会随 insertBatch 静默丢失");
        assertEquals(List.of(code), messages.findById(messageId).orElseThrow().getInputSchemas());
    }

    @Test
    @DisplayName("轮次投影的窄查询（findUserMessages）带出 input_schemas 列")
    void narrowUserQueryCarriesInputSchemasColumn() {
        long messageId = 9401L;
        CodeReviewSchema code = codeReview();
        saveUserMessage(messageId, List.of(code), "single");

        List<SessionMessage> rows = messages.findUserMessages(SESSION, TURN);

        assertEquals(1, rows.size());
        assertEquals(List.of(code), rows.getFirst().getInputSchemas(),
                "窄查询漏选 input_schemas 列：刷新后的历史与实时轮次都拿不到 Schema");
    }

    /** {@code text} 为 "single" 时写一段可直接反序列化的用户消息载荷，便于只读正文的路径也能跑通。 */
    private void saveUserMessage(long messageId, List<ChatInputSchema> schemas, String text) {
        messages.save(SessionMessage.builder()
                .id(messageId).sessionId(SESSION).turnId(TURN)
                .type(SessionMessageType.USER).text(text)
                .inputSchemas(schemas)
                .createTime(Instant.now())
                .build(), SESSION);
    }

    private String rawColumn(long messageId) {
        return database.queryString("select input_schemas from session_message where id = " + messageId);
    }

    private static int occurrences(String text, String needle) {
        int count = 0;
        for (int index = text.indexOf(needle); index >= 0; index = text.indexOf(needle, index + needle.length())) {
            count++;
        }
        return count;
    }
}
