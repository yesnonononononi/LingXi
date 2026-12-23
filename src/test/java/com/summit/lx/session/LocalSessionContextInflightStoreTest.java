package com.summit.lx.session;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.core.conversation.message.Message;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.lx.session.infrastructure.context.LocalSessionContextFileStore;
import com.summit.lx.session.infrastructure.context.LocalSessionContextInflightStore;
import com.summit.lx.workflow.infrastructure.config.JsonConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/** {@link LocalSessionContextInflightStore} 的增量读写、尾行容错与目录隔离测试。 */
class LocalSessionContextInflightStoreTest {

    private final ObjectMapper mapper = new JsonConfig().objectMapper();

    @TempDir
    Path dataDir;

    private LocalSessionContextInflightStore store() {
        return new LocalSessionContextInflightStore(dataDir.toString(), mapper);
    }

    private Path walFile(long sessionId, String executionId) {
        return dataDir.resolve("session-context")
                .resolve(Long.toString(sessionId))
                .resolve("inflight-" + executionId + ".jsonl");
    }

    @Test
    void rewriteAndAppendPersistMessagesIncrementally() {
        LocalSessionContextInflightStore store = store();
        long sessionId = 101L;
        String executionId = "2001";

        assertFalse(store.append(sessionId, executionId, List.of(UserMessageEntity.from("missing"))));

        store.rewrite(sessionId, executionId, List.of(UserMessageEntity.from("q1")));
        assertTrue(store.append(sessionId, executionId, List.of(
                AiMessageEntity.builder().text("a1").build(),
                UserMessageEntity.from("q2"))));

        List<Message> restored = store.readTolerant(sessionId, executionId).orElseThrow();
        assertEquals(3, restored.size());
        assertEquals("q1", restored.get(0).text());
        assertEquals("a1", restored.get(1).text());
        assertEquals("q2", restored.get(2).text());
    }

    @Test
    void readTolerantDropsTornLastLineButRejectsCorruptMiddleLine() throws Exception {
        LocalSessionContextInflightStore store = store();
        long sessionId = 102L;

        store.rewrite(sessionId, "2002", List.of(
                UserMessageEntity.from("q1"),
                AiMessageEntity.builder().text("a1").build()));
        Files.writeString(walFile(sessionId, "2002"), "{\"type\":\"USER\",", StandardCharsets.UTF_8,
                StandardOpenOption.APPEND);

        List<Message> recovered = store.readTolerant(sessionId, "2002").orElseThrow();
        assertEquals(2, recovered.size());
        assertEquals("q1", recovered.get(0).text());
        assertEquals("a1", recovered.get(1).text());

        store.rewrite(sessionId, "2003", List.of(UserMessageEntity.from("q1")));
        Files.writeString(walFile(sessionId, "2003"),
                "{\"broken\":\n" + mapper.writeValueAsString(AiMessageEntity.builder().text("a1").build()) + "\n",
                StandardCharsets.UTF_8, StandardOpenOption.APPEND);

        assertEquals(Optional.empty(), store.readTolerant(sessionId, "2003"));
    }

    @Test
    void deleteAllForSessionRemovesInflightFilesOnlyAndPreservesCommittedBodies() throws Exception {
        LocalSessionContextInflightStore inflightStore = store();
        LocalSessionContextFileStore committedStore = new LocalSessionContextFileStore(dataDir.toString(), mapper);
        long sessionId = 103L;

        String bodyId = committedStore.write(sessionId, List.of(UserMessageEntity.from("committed")));
        inflightStore.rewrite(sessionId, "2004", List.of(UserMessageEntity.from("inflight-1")));
        inflightStore.rewrite(sessionId, "2005", List.of(UserMessageEntity.from("inflight-2")));
        Path part = dataDir.resolve("session-context").resolve("103").resolve("inflight-2004-temp.part");
        Files.writeString(part, "partial", StandardCharsets.UTF_8);

        inflightStore.deleteAllForSession(sessionId);

        assertFalse(Files.exists(walFile(sessionId, "2004")));
        assertFalse(Files.exists(walFile(sessionId, "2005")));
        assertFalse(Files.exists(part));
        List<Message> committed = committedStore.read(sessionId, bodyId);
        assertEquals(1, committed.size());
        assertEquals("committed", committed.get(0).text());

        committedStore.delete(sessionId, bodyId);
        assertFalse(Files.exists(dataDir.resolve("session-context").resolve("103")));
    }
}
