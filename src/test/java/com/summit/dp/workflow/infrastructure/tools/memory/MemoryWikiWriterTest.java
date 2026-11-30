package com.summit.dp.workflow.infrastructure.tools.memory;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.runtime.workspace.Workspace;
import com.summit.core.runtime.workspace.WorkspaceBridge;
import com.summit.core.runtime.workspace.WorkspaceFiles;
import com.summit.core.tool.ConcurrentPolicy;
import com.summit.core.tool.ToolDefinition;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.dp.execution.ExecutionAttributes;
import com.summit.dp.shared.utils.TokenEstimatorTestSupport;
import com.summit.dp.tools.application.port.ToolCatalog;
import com.summit.dp.workflow.infrastructure.memory.MemorySettings;
import com.summit.dp.workflow.infrastructure.tools.config.AnnotatedToolTestDefinitions;
import com.summit.dp.workflow.infrastructure.tools.file.FileEditRecorder;
import com.summit.dp.workflow.infrastructure.tools.file.FileEditReport;
import com.summit.runtime.workspace.LocalWorkspace;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.ObjectProvider;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class MemoryWikiWriterTest {
    @TempDir
    Path project;
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void supportsCreateOverrideAppendAndRefreshesIndexImmediately() throws Exception {
        MemoryWikiIndexCache indexes = new MemoryWikiIndexCache();
        ObjectProvider<MemoryWikiManager> provider = provider(".lingxi/memory/wiki", indexes, 500);
        MemoryWikiWriter writer = writer(provider);
        MemoryWikiLoader loader = new MemoryWikiLoader(mapper, provider);
        MemoryWikiSearchTool search = new MemoryWikiSearchTool(mapper, provider);
        Workspace workspace = new LocalWorkspace("project", project.toString());

        ToolExecuteResult created = execute(writer, workspace,
                "{\"wikiName\":\"子域/新模块.md\",\"mode\":\"CREATE\",\"content\":\"# 新模块\\n第一行\"}");
        assertTrue(created.isSuccess(), created.getToolOutput());
        JsonNode createdJson = mapper.readTree(created.getToolOutput());
        assertEquals("子域/新模块.md", createdJson.path("wikiName").asText());
        assertEquals("CREATE", createdJson.path("mode").asText());
        assertTrue(createdJson.path("created").asBoolean());
        assertEquals(0, createdJson.path("warnings").size());

        // 写完立即可被 load_memory / search_wiki 读到，无需重建缓存或重启。
        assertEquals("# 新模块\n第一行", execute(loader, workspace, "{\"wikiName\":\"子域/新模块.md\"}").getToolOutput());
        JsonNode searchHit = mapper.readTree(execute(search, workspace, "{\"keyword\":\"新模块\"}").getToolOutput());
        assertEquals(1, searchHit.path("total").asInt());

        ToolExecuteResult appended = execute(writer, workspace,
                "{\"wikiName\":\"子域/新模块.md\",\"mode\":\"APPEND\",\"content\":\"\\n第二行\"}");
        assertTrue(appended.isSuccess(), appended.getToolOutput());
        assertFalse(mapper.readTree(appended.getToolOutput()).path("created").asBoolean());
        assertEquals("# 新模块\n第一行\n第二行", execute(loader, workspace, "{\"wikiName\":\"子域/新模块.md\"}").getToolOutput());

        ToolExecuteResult overridden = execute(writer, workspace,
                "{\"wikiName\":\"子域/新模块.md\",\"content\":\"已精简正文\"}");
        assertTrue(overridden.isSuccess(), overridden.getToolOutput());
        assertEquals("已精简正文", execute(loader, workspace, "{\"wikiName\":\"子域/新模块.md\"}").getToolOutput());
    }

    @Test
    void localEditReplacesInsertsAndDeletesInsideExistingWiki() throws Exception {
        Path wikiDir = Files.createDirectories(project.resolve(".lingxi/memory/wiki"));
        Files.writeString(wikiDir.resolve("模块.md"), "# 模块\n旧结论\n尾巴\n", StandardCharsets.UTF_8);

        ObjectProvider<MemoryWikiManager> provider = provider(".lingxi/memory/wiki", new MemoryWikiIndexCache(), 500);
        MemoryWikiWriter writer = writer(provider);
        MemoryWikiLoader loader = new MemoryWikiLoader(mapper, provider);
        Workspace workspace = new LocalWorkspace("project", project.toString());

        ToolExecuteResult replaced = execute(writer, workspace, mapper.writeValueAsString(Map.of(
                "wikiName", "模块.md", "mode", "EDIT", "type", "REPLACE",
                "oldText", "旧结论", "newText", "新结论")));
        assertTrue(replaced.isSuccess(), replaced.getToolOutput());
        JsonNode receipt = mapper.readTree(replaced.getToolOutput());
        assertEquals("EDIT", receipt.path("mode").asText());
        assertFalse(receipt.path("created").asBoolean());
        // 局部修改同样登记差异，前端按 metadata 里的 fileEdit 定位，回执不带正文。
        assertTrue(replaced.getToolMetaData().containsKey("fileEdit"), replaced.getToolMetaData().toString());
        assertEquals("# 模块\n新结论\n尾巴\n", wiki(loader, workspace));

        ToolExecuteResult inserted = execute(writer, workspace, mapper.writeValueAsString(Map.of(
                "wikiName", "模块.md", "mode", "EDIT", "type", "INSERT_AFTER",
                "anchor", "新结论", "newText", "\n补充一行")));
        assertTrue(inserted.isSuccess(), inserted.getToolOutput());
        assertEquals("# 模块\n新结论\n补充一行\n尾巴\n", wiki(loader, workspace));

        ToolExecuteResult deleted = execute(writer, workspace, mapper.writeValueAsString(Map.of(
                "wikiName", "模块.md", "mode", "EDIT", "type", "DELETE",
                "oldText", "补充一行\n")));
        assertTrue(deleted.isSuccess(), deleted.getToolOutput());
        assertEquals("# 模块\n新结论\n尾巴\n", wiki(loader, workspace));
    }

    @Test
    void localEditRejectsAmbiguousOrMissingFragmentWithoutTouchingTheFile() throws Exception {
        Path wikiDir = Files.createDirectories(project.resolve(".lingxi/memory/wiki"));
        String original = "# 模块\n重复片段\n重复片段\n";
        Files.writeString(wikiDir.resolve("模块.md"), original, StandardCharsets.UTF_8);

        ObjectProvider<MemoryWikiManager> provider = provider(".lingxi/memory/wiki", new MemoryWikiIndexCache(), 500);
        MemoryWikiWriter writer = writer(provider);
        Workspace workspace = new LocalWorkspace("project", project.toString());

        for (String badArgs : List.of(
                mapper.writeValueAsString(Map.of("wikiName", "模块.md", "mode", "EDIT", "type", "REPLACE",
                        "oldText", "重复片段", "newText", "改一次")),
                mapper.writeValueAsString(Map.of("wikiName", "模块.md", "mode", "EDIT", "type", "REPLACE",
                        "oldText", "不存在的片段", "newText", "改一次")),
                mapper.writeValueAsString(Map.of("wikiName", "模块.md", "mode", "EDIT",
                        "oldText", "重复片段", "newText", "改一次")),
                mapper.writeValueAsString(Map.of("wikiName", "模块.md", "mode", "EDIT", "type", "跳转")),
                mapper.writeValueAsString(Map.of("wikiName", "缺失.md", "mode", "EDIT", "type", "DELETE",
                        "oldText", "重复片段")))) {
            ToolExecuteResult rejected = execute(writer, workspace, badArgs);
            assertFalse(rejected.isSuccess(), badArgs);
            assertEquals(original, Files.readString(wikiDir.resolve("模块.md"), StandardCharsets.UTF_8));
        }
    }

    @Test
    void returnsOverLimitCatalogAndSimilarNameWarningsWithoutBlockingWrite() throws Exception {
        Path wikiDir = Files.createDirectories(project.resolve(".lingxi/memory/wiki"));
        for (int i = 0; i < MemoryWikiLimits.MAX_ENTRIES; i++) {
            Files.writeString(wikiDir.resolve("module-%02d.md".formatted(i)), "旧模块", StandardCharsets.UTF_8);
        }
        Files.writeString(wikiDir.resolve("Token审计.md"), "已有审计模块", StandardCharsets.UTF_8);

        MemoryWikiIndexCache indexes = new MemoryWikiIndexCache();
        ObjectProvider<MemoryWikiManager> provider = provider(".lingxi/memory/wiki", indexes, 20);
        MemoryWikiWriter writer = writer(provider);
        Workspace workspace = new LocalWorkspace("project", project.toString());

        String longBody = "超限正文内容，包含很多验证细节".repeat(3);
        ToolExecuteResult result = execute(writer, workspace, mapper.writeValueAsString(Map.of(
                "wikiName", "Token 审计面板.md",
                "mode", "CREATE",
                "content", longBody)));
        assertTrue(result.isSuccess(), result.getToolOutput());
        JsonNode json = mapper.readTree(result.getToolOutput());
        assertTrue(json.path("estimatedTokens").asInt() > 20);
        assertEquals(32, json.path("totalWikis").asInt());
        List<String> warnings = new java.util.ArrayList<>();
        json.path("warnings").forEach(node -> warnings.add(node.asText()));
        assertTrue(warnings.stream().anyMatch(w -> w.contains("单篇 wiki 超限提醒")
                && w.contains("15 token") && w.contains("低水位目标")), warnings.toString());
        assertTrue(warnings.stream().anyMatch(w -> w.contains("wiki 目录超限提醒")), warnings.toString());
        assertTrue(warnings.stream().anyMatch(w -> w.contains("疑似重名 wiki 提醒") && w.contains("Token审计.md")),
                warnings.toString());
        assertEquals(longBody, Files.readString(wikiDir.resolve("Token 审计面板.md"), StandardCharsets.UTF_8));
        // wiki 超限只返回 warnings 提醒主模型自行整理，不触发旁路改写或备份。
        assertFalse(Files.exists(project.resolve(".lingxi/memory/.backup")));
    }

    @Test
    void rejectsInvalidPathsModesAndUnboundWorkspace() throws Exception {
        Path wikiDir = Files.createDirectories(project.resolve(".lingxi/memory/wiki"));
        Files.writeString(wikiDir.resolve("existing.md"), "已有", StandardCharsets.UTF_8);

        MemoryWikiIndexCache indexes = new MemoryWikiIndexCache();
        ObjectProvider<MemoryWikiManager> provider = provider(".lingxi/memory/wiki", indexes, 500);
        MemoryWikiWriter writer = writer(provider);
        Workspace workspace = new LocalWorkspace("project", project.toString());

        ToolExecuteResult unbound = writer.execute(ToolExecution.builder().workspace(workspace)
                .args("{\"wikiName\":\"a.md\",\"content\":\"x\"}").build());
        assertFalse(unbound.isSuccess());
        assertTrue(unbound.getToolOutput().contains("当前会话未指定项目"), unbound.getToolOutput());

        for (String badArgs : List.of(
                "{\"wikiName\":\"plain.txt\",\"content\":\"x\"}",
                "{\"wikiName\":\"../secret.md\",\"content\":\"x\"}",
                "{\"wikiName\":\".lingxi/memory/wiki/a.md\",\"content\":\"x\"}",
                "{\"wikiName\":\"/abs.md\",\"content\":\"x\"}",
                "{\"wikiName\":\"existing.md\",\"mode\":\"CREATE\",\"content\":\"x\"}",
                "{\"wikiName\":\"missing.md\",\"mode\":\"APPEND\",\"content\":\"x\"}",
                "{\"wikiName\":\"existing.md\",\"mode\":\"APPEND\",\"content\":\"\"}",
                "{\"wikiName\":\"existing.md\",\"mode\":\"DELETE\",\"content\":\"x\"}",
                "{\"wikiName\":\"existing.md\",\"mode\":\"EDIT\",\"type\":\"REPLACE\",\"oldText\":\"已有\"}")) {
            ToolExecuteResult rejected = execute(writer, workspace, badArgs);
            assertFalse(rejected.isSuccess(), badArgs);
        }
    }

    @Test
    void bridgeWriteFailureReturnsErrorAndDoesNotPoisonCache() throws Exception {
        Path wikiDir = Files.createDirectories(project.resolve(".lingxi/memory/wiki"));
        Files.writeString(wikiDir.resolve("stable.md"), "稳定条目", StandardCharsets.UTF_8);

        WorkspaceFiles files = mock(WorkspaceFiles.class);
        when(files.exists(any())).thenReturn(false);
        doThrow(new IOException("沙箱拒绝写入")).when(files).writeString(any(), anyString(), any());

        Workspace workspace = mock(Workspace.class);
        when(workspace.workDir()).thenReturn(project.toString());
        when(workspace.resolve(anyString())).thenAnswer(inv -> project.resolve((String) inv.getArgument(0)));
        WorkspaceBridge bridge = mock(WorkspaceBridge.class);
        when(bridge.files()).thenReturn(files);
        when(workspace.bridge()).thenReturn(bridge);

        MemoryWikiIndexCache indexes = new MemoryWikiIndexCache();
        ObjectProvider<MemoryWikiManager> provider = provider(".lingxi/memory/wiki", indexes, 500);
        MemoryWikiWriter writer = writer(provider);
        ToolExecuteResult failed = execute(writer, workspace,
                "{\"wikiName\":\"blocked.md\",\"mode\":\"CREATE\",\"content\":\"待写入\"}");
        assertFalse(failed.isSuccess());
        assertTrue(failed.getToolOutput().contains("沙箱拒绝写入"));

        // 缓存仍保持真实目录状态，不包含失败的 blocked.md。
        MemoryWikiLoader loader = new MemoryWikiLoader(mapper, provider);
        Workspace local = new LocalWorkspace("project", project.toString());
        JsonNode listing = mapper.readTree(execute(loader, local, "{}").getToolOutput());
        assertEquals(1, listing.path("total").asInt());
        assertEquals("stable.md", listing.path("wikis").get(0).asText());
    }

    @Test
    void toolSchemaRegistersWriterAsSerialMutation() throws Exception {
        ObjectProvider<MemoryWikiManager> provider = provider(".lingxi/memory/wiki", new MemoryWikiIndexCache(), 500);
        MemoryWikiWriter writer = writer(provider);
        ToolDefinition<MemoryWikiWriter> definition = AnnotatedToolTestDefinitions.create(MemoryWikiWriter.class, writer);
        assertEquals(ToolCatalog.WRITE_WIKI, definition.name());
        assertEquals(ConcurrentPolicy.SERIAL_MUTATION, definition.concurrentPolicy());
        JsonNode schema = mapper.readTree(definition.parametersJsonSchema());
        assertEquals("string", schema.path("properties").path("wikiName").path("type").asText());
        assertEquals("string", schema.path("properties").path("content").path("type").asText());
        assertEquals("string", schema.path("properties").path("mode").path("type").asText());
        // 局部修改的参数与 edit_file 同名，模型无需为 wiki 另学一套字段。
        for (String localField : List.of("type", "anchor", "oldText", "newText")) {
            assertEquals("string", schema.path("properties").path(localField).path("type").asText(), localField);
        }
        assertEquals(List.of("wikiName"), mapper.convertValue(schema.path("required"), List.class));
    }

    private String wiki(MemoryWikiLoader loader, Workspace workspace) {
        return execute(loader, workspace, "{\"wikiName\":\"模块.md\"}").getToolOutput();
    }

    private MemoryWikiWriter writer(ObjectProvider<MemoryWikiManager> provider) {
        FileEditRecorder recorder = mock(FileEditRecorder.class);
        when(recorder.record(any(), any())).thenAnswer(invocation ->
                new FileEditReport(invocation.getArgument(1), null, null));
        return new MemoryWikiWriter(provider,
                new WikiWriteReportAssembler(mapper, TokenEstimatorTestSupport.charCount(), recorder));
    }

    @SuppressWarnings("unchecked")
    private ObjectProvider<MemoryWikiManager> provider(String relativeLocation, MemoryWikiIndexCache indexes, int maxTokens) {
        MemorySettings settings = new MemorySettings();
        settings.getWiki().setMaxTokens(maxTokens);
        ObjectProvider<MemoryWikiManager> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenAnswer(
                invocation -> new MemoryWikiManager(relativeLocation, indexes, settings));
        return provider;
    }

    private ToolExecuteResult execute(com.summit.core.tool.ToolExecutor executor, Workspace workspace, String args) {
        return executor.execute(ToolExecution.builder().workspace(workspace).args(args)
                .attributes(Map.of(ExecutionAttributes.WORKSPACE_ID, "101")).build());
    }
}
