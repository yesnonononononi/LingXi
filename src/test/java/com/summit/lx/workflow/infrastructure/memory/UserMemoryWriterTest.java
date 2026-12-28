package com.summit.lx.workflow.infrastructure.memory;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.tool.ConcurrentPolicy;
import com.summit.core.tool.ToolDefinition;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.lx.shared.utils.TokenEstimatorTestSupport;
import com.summit.lx.tools.application.port.ToolCatalog;
import com.summit.lx.workflow.infrastructure.tools.config.AnnotatedToolTestDefinitions;
import com.summit.lx.workflow.infrastructure.tools.file.FileEditRecorder;
import com.summit.lx.workflow.infrastructure.tools.file.edit.EditDiffer;
import com.summit.lx.workflow.infrastructure.tools.file.record.ContentDigest;
import com.summit.lx.workflow.infrastructure.tools.file.record.DefaultFileRecordManager;
import com.summit.lx.workflow.infrastructure.tools.file.record.FileRecord;
import com.summit.lx.workflow.infrastructure.tools.file.record.FileRecordManager;
import com.summit.lx.workflow.infrastructure.tools.file.record.InMemoryFileRecordStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class UserMemoryWriterTest {

    private static final String EXECUTION = "user-memory-exec";
    private static final String TURN = "31";

    @TempDir
    Path tempDir;
    private final ObjectMapper mapper = new ObjectMapper();
    private final FileRecordManager records = new DefaultFileRecordManager(new InMemoryFileRecordStore());

    @Test
    void appendAndOverrideWorkWithoutProjectWorkspace() throws Exception {
        Path memoryFile = tempDir.resolve("user/memory.md");
        CompactModelClient compactClient = mock(CompactModelClient.class);
        UserMemoryWriter writer = writer(memoryFile, 3000, compactClient);

        ToolExecuteResult first = writer.execute(call("{\"content\":\"- 规则一\"}"));
        assertTrue(first.isSuccess(), first.getToolOutput());
        ToolExecuteResult second = writer.execute(call("{\"content\":\"- 规则二\",\"mode\":\"APPEND\"}"));
        assertTrue(second.isSuccess(), second.getToolOutput());
        assertEquals("- 规则一\n- 规则二", Files.readString(memoryFile, StandardCharsets.UTF_8));

        ToolExecuteResult overridden = writer.execute(call("{\"content\":\"- 精简规则\",\"mode\":\"OVERRIDE\"}"));
        assertTrue(overridden.isSuccess(), overridden.getToolOutput());
        assertEquals("- 精简规则", Files.readString(memoryFile, StandardCharsets.UTF_8));
        assertTrue(Files.isRegularFile(tempDir.resolve("user/.backup/memory.md.bak")));
        verifyNoInteractions(compactClient);

        List<FileRecord> registered = records.listRecords(EXECUTION);
        assertEquals(3, registered.size(), "三次写入各登记一条改动记录");
        assertNull(registered.getFirst().baseline(), "首次写盘前文件不存在，首条就是新建基线");
        assertEquals(ContentDigest.compute("- 精简规则"), registered.getLast().contentDigest(),
                "摘要取落盘后的最终全文，链上靠它认出末态");
        assertEquals(TURN, registered.getFirst().turnId(), "轮次取自事件元数据，不是执行标识");
        assertNotNull(overridden.getToolMetaData().get("fileEdit"), "改动随工具结束事件下发定位元数据");
    }

    @Test
    void overLimitTriggersCompactionAtMostOnceAndStopsEvenIfStillOverLimit() throws Exception {
        Path memoryFile = tempDir.resolve("user/memory.md");
        CompactModelClient compactClient = mock(CompactModelClient.class);
        when(compactClient.chat(any(), anyString(), anyString(), any()))
                .thenReturn(Optional.of("- 合并后依然略超三十字符但已经精简过的长期规则条目"));
        UserMemoryWriter writer = writer(memoryFile, 25, compactClient);

        ToolExecuteResult result = writer.execute(call("{\"content\":\"" + "重复偏好规则".repeat(12) + "\"}"));
        assertTrue(result.isSuccess(), result.getToolOutput());
        JsonNode json = mapper.readTree(result.getToolOutput());
        assertTrue(json.path("autoCompacted").asBoolean());
        assertTrue(json.path("estimatedTokens").asInt() > 25);
        assertTrue(json.path("warnings").toString().contains("User Long-Term Memory Limit Warning"));
        assertTrue(json.path("warnings").toString().contains("18 tokens"));
        assertTrue(json.path("warnings").toString().contains("low-watermark target"));
        verify(compactClient, times(1)).chat(any(), anyString(), anyString(), any());
        String finalContent = Files.readString(memoryFile, StandardCharsets.UTF_8);
        assertEquals(ContentDigest.compute(finalContent), records.listRecords(EXECUTION).getLast().contentDigest(),
                "自动精简的改写也是这次调用造成的，登记的摘要取精简后的全文");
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
        return new UserMemoryWriter(mapper, store, compaction, new FileEditRecorder(new EditDiffer(), records));
    }

    /** 真实链路里执行标识与业务轮次都由框架注入，改动记录靠它们定位。 */
    private ToolExecution call(String args) {
        return ToolExecution.builder().executionId(EXECUTION).eventMetaData(Map.of("turnId", TURN)).args(args).build();
    }
}
