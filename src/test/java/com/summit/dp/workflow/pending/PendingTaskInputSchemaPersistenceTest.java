package com.summit.dp.workflow.pending;

import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.support.H2TestDatabase;
import com.summit.dp.workflow.infrastructure.config.JsonConfig;
import com.summit.dp.turn.domain.model.SubmitMode;
import com.summit.dp.workflow.domain.pending.model.PendingTask;
import com.summit.dp.workflow.infrastructure.persistence.mapper.PendingTaskMapper;
import com.summit.dp.workflow.infrastructure.persistence.repository.PendingTaskRepositoryImpl;
import com.summit.dp.session.domain.model.ChatInputSchema;
import com.summit.dp.session.domain.model.CodeReviewSchema;
import com.summit.dp.session.domain.model.ImageReviewSchema;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@code pending_task.input_schemas} 列的真实 H2 往返（设计第 7 章、第 10 章验收清单第 9 条）。
 *
 * <p>排队任务跨重启才派发，Schema 若没落住就等于派发时丢了评论；列形态（CLOB、多态 type）
 * 只有真库能验。</p>
 */
class PendingTaskInputSchemaPersistenceTest {

    private static final long SESSION = 700L;

    private H2TestDatabase database;
    private PendingTaskRepositoryImpl tasks;

    private static CodeReviewSchema codeReview() {
        return new CodeReviewSchema("D:/Code/LingXi/src/PendingTask.java",
                List.of(new CodeReviewSchema.Item(5, 5, List.of("class PendingTask {"), "补上文档注释")));
    }

    private static ImageReviewSchema imageReview() {
        return new ImageReviewSchema(
                new ImageReviewSchema.ImageRef(null, "a1b2c3d4", "panel.png"),
                List.of(new ImageReviewSchema.Item(
                        new ImageReviewSchema.ImageRef(null, "e5f60718", "crop.png"),
                        new ImageReviewSchema.NormalizedRect(0.1, 0.2, 0.3, 0.4), "按钮间距太挤")));
    }

    @BeforeEach
    void setup() throws Exception {
        database = H2TestDatabase.create("PendingTaskInputSchemaPersistenceTest");
        SqlSessionFactory factory = database.sessionFactory(PendingTaskMapper.class);
        PendingTaskMapper mapper = H2TestDatabase.sqlSession(factory).getMapper(PendingTaskMapper.class);
        tasks = new PendingTaskRepositoryImpl(mapper, new JsonConfig().objectMapper());
    }

    @AfterEach
    void shutdown() {
        database.shutdown();
    }

    @Test
    @DisplayName("带 Schema 的任务往返不变，且每条 Schema 只写出一个 type 判别字段")
    void roundTripKeepsBothSchemaTypesAndWritesOneTypeFieldPerSchema() {
        long taskId = 2107000000000000501L;
        List<ChatInputSchema> schemas = List.of(codeReview(), imageReview());
        tasks.save(PendingTask.enqueue(taskId, SESSION, "排队里带评论",
                List.of(), schemas, 9L, "/ws-3", SubmitMode.AUTO, null, Instant.now()));

        String json = rawColumn(taskId);
        assertNotNull(json, "有 Schema 的任务必须写出 CLOB");
        assertTrue(json.contains("\"type\":\"code_review\""), json);
        assertTrue(json.contains("\"type\":\"image_review\""), json);
        assertEquals(2, occurrences(json, "\"type\""),
                "每条 Schema 只应写出一个 type 判别字段: " + json);

        PendingTask loaded = tasks.findById(taskId).orElseThrow();
        assertEquals(schemas, loaded.getInputSchemas(),
                "重启后派发要原样还原，含图片引用与选区；落库 JSON=" + json);
    }

    @Test
    @DisplayName("旧任务（列为 NULL）读回空列表，不把整个队列拖崩")
    void legacyNullColumnReadsBackAsEmptySchemas() {
        long taskId = 2107000000000000502L;
        tasks.save(PendingTask.enqueue(taskId, SESSION, "早于本列的排队任务",
                List.of(), 9L, "/ws-3", SubmitMode.AUTO, null, Instant.now()));

        assertNull(rawColumn(taskId));
        assertTrue(tasks.findById(taskId).orElseThrow().getInputSchemas().isEmpty());
    }

    @Test
    @DisplayName("坏 Schema 不静默丢评论：队列停在原地并明确报错")
    void corruptColumnFailsLoudlyInsteadOfDroppingTheComment() {
        long taskId = 2107000000000000503L;
        tasks.save(PendingTask.enqueue(taskId, SESSION, "排队里带评论",
                List.of(), List.of(codeReview()), 9L, "/ws-3", SubmitMode.AUTO, null, Instant.now()));
        database.execute("update pending_task set input_schemas = 'not-json' where id = " + taskId);

        ClientException rejected = assertThrows(ClientException.class, () -> tasks.findById(taskId));
        assertTrue(rejected.getMessage().contains("待发送输入 Schema 读取失败"), rejected.getMessage());
    }

    private String rawColumn(long taskId) {
        return database.queryString("select input_schemas from pending_task where id = " + taskId);
    }

    private static int occurrences(String text, String needle) {
        int count = 0;
        for (int index = text.indexOf(needle); index >= 0; index = text.indexOf(needle, index + needle.length())) {
            count++;
        }
        return count;
    }
}
