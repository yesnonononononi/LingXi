package com.summit.dp.workflow.infrastructure.memory;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.tool.ConcurrentPolicy;
import com.summit.core.tool.ToolDefinition;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.dp.shared.utils.TokenEstimatorTestSupport;
import com.summit.dp.tools.application.port.ToolCatalog;
import com.summit.dp.workflow.infrastructure.tools.config.AnnotatedToolTestDefinitions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class UserMemoryWriterTest {

    @TempDir
    Path tempDir;
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void appendAndOverrideWorkWithoutProjectWorkspace() throws Exception {
        Path memoryFile = tempDir.resolve("user/memory.md");
        CompactModelClient compactClient = mock(CompactModelClient.class);
        UserMemoryWriter writer = writer(memoryFile, 3000, compactClient);

        ToolExecuteResult first = writer.execute(ToolExecution.builder()
                .args("{\"content\":\"- 规则一\"}").build());
        assertTrue(first.isSuccess(), first.getToolOutput());
        ToolExecuteResult second = writer.execute(ToolExecution.builder()
                .args("{\"content\":\"- 规则二\",\"mode\":\"APPEND\"}").build());
        assertTrue(second.isSuccess(), second.getToolOutput());
        assertEquals("- 规则一\n- 规则二", Files.readString(memoryFile, StandardCharsets.UTF_8));

        ToolExecuteResult overridden = writer.execute(ToolExecution.builder()
                .args("{\"content\":\"- 精简规则\",\"mode\":\"OVERRIDE\"}").build());
        assertTrue(overridden.isSuccess(), overridden.getToolOutput());
        assertEquals("- 精简规则", Files.readString(memoryFile, StandardCharsets.UTF_8));
        assertTrue(Files.isRegularFile(tempDir.resolve("user/.backup/memory.md.bak")));
        verifyNoInteractions(compactClient);
    }

    @Test
    void overLimitTriggersCompactionAtMostOnceAndStopsEvenIfStillOverLimit() throws Exception {
        Path memoryFile = tempDir.resolve("user/memory.md");
        CompactModelClient compactClient = mock(CompactModelClient.class);
        when(compactClient.chat(anyString(), anyString()))
                .thenReturn(Optional.of("- 合并后依然略超三十字符但已经精简过的长期规则条目"));
        UserMemoryWriter writer = writer(memoryFile, 25, compactClient);

        ToolExecuteResult result = writer.execute(ToolExecution.builder()
                .args("{\"content\":\"" + "重复偏好规则".repeat(12) + "\"}").build());
        assertTrue(result.isSuccess(), result.getToolOutput());
        JsonNode json = mapper.readTree(result.getToolOutput());
        assertTrue(json.path("autoCompacted").asBoolean());
        assertTrue(json.path("estimatedTokens").asInt() > 25);
        assertTrue(json.path("warnings").toString().contains("用户长期记忆超限提醒"));
        assertTrue(json.path("warnings").toString().contains("18 token"));
        assertTrue(json.path("warnings").toString().contains("低水位目标"));
        verify(compactClient, times(1)).chat(anyString(), anyString());
    }

    @Test
    void toolDefinitionRegistersAsSerialMutation() {
        UserMemoryWriter writer = writer(tempDir.resolve("user/memory.md"), 3000, mock(CompactModelClient.class));
        ToolDefinition<UserMemoryWriter> def = AnnotatedToolTestDefinitions.create(UserMemoryWriter.class, writer);
        assertEquals(ToolCatalog.WRITE_USER_MEMORY, def.name());
        assertEquals(ConcurrentPolicy.SERIAL, def.concurrentPolicy());
        assertTrue(def.hasSideEffects());
    }

    private UserMemoryWriter writer(Path memoryFile, int maxTokens, CompactModelClient compactClient) {
        MemorySettings settings = new MemorySettings();
        settings.getUser().setLocation(memoryFile.toString());
        settings.getUser().setMaxTokens(maxTokens);
        settings.getWiki().setMaxTokens(maxTokens);
        UserMemoryStore store = new UserMemoryStore(settings);
        MemoryCompactionService compaction = new MemoryCompactionService(
                compactClient, TokenEstimatorTestSupport.charCount(), settings);
        return new UserMemoryWriter(mapper, store, compaction);
    }
}
