package com.summit.lx.workflow.infrastructure.tools.memory;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.runtime.workspace.Workspace;
import com.summit.core.runtime.workspace.WorkspaceBridge;
import com.summit.core.runtime.workspace.WorkspaceFiles;
import com.summit.core.tool.ConcurrentPolicy;
import com.summit.core.tool.ToolDefinition;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.shared.utils.TokenEstimatorTestSupport;
import com.summit.lx.tools.application.port.ToolCatalog;
import com.summit.lx.workflow.infrastructure.memory.MemorySettings;
import com.summit.lx.workflow.infrastructure.tools.config.AnnotatedToolTestDefinitions;
import com.summit.lx.workflow.infrastructure.tools.file.FileEditRecorder;
import com.summit.lx.workflow.infrastructure.tools.file.FileEditReport;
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
    void returnsOverLimitCatalogAndSimilarNameWarningsWithoutBlockingWrite() throws Exception {
        Path wikiDir = Files.createDirectories(project.resolve(".lingxi/memory/wiki"));
        for (int i = 0; i < MemorySettings.DEFAULT_WIKI_MAX_ENTRIES; i++) {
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
        assertTrue(warnings.stream().anyMatch(w -> w.contains("Wiki Token Limit Warning")
                && w.contains("15 tokens") && w.contains("low-watermark target")), warnings.toString());
        assertTrue(warnings.stream().anyMatch(w -> w.contains("Wiki Catalog Limit Warning")), warnings.toString());
        assertTrue(warnings.stream().anyMatch(w -> w.contains("Possible Duplicate Wiki Warning") && w.contains("Token审计.md")),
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
        assertTrue(unbound.getToolOutput().contains("No project workspace is bound to this session"), unbound.getToolOutput());

        for (String badArgs : List.of(
                "{\"wikiName\":\"plain.txt\",\"content\":\"x\"}",
                "{\"wikiName\":\"../secret.md\",\"content\":\"x\"}",
                "{\"wikiName\":\".lingxi/memory/wiki/a.md\",\"content\":\"x\"}",
                "{\"wikiName\":\"/abs.md\",\"content\":\"x\"}",
                "{\"wikiName\":\"existing.md\",\"mode\":\"CREATE\",\"content\":\"x\"}",
                "{\"wikiName\":\"missing.md\",\"mode\":\"APPEND\",\"content\":\"x\"}",
                "{\"wikiName\":\"existing.md\",\"mode\":\"APPEND\",\"content\":\"\"}",
                "{\"wikiName\":\"existing.md\",\"mode\":\"DELETE\",\"content\":\"x\"}",
                // EDIT 已拆成独立工具，这里不再是被接受的模式。
                "{\"wikiName\":\"existing.md\",\"mode\":\"EDIT\",\"type\":\"REPLACE\",\"oldText\":\"已有\",\"newText\":\"x\"}")) {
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
        assertEquals(ConcurrentPolicy.SERIAL, definition.concurrentPolicy());
        assertTrue(definition.hasSideEffects());
        JsonNode schema = mapper.readTree(definition.parametersJsonSchema());
        assertEquals("string", schema.path("properties").path("wikiName").path("type").asText());
        assertEquals("string", schema.path("properties").path("content").path("type").asText());
        assertEquals("string", schema.path("properties").path("mode").path("type").asText());
        // 局部修改的字段整体搬去 edit_wiki，本工具不再暴露它们。
        assertTrue(schema.path("properties").path("oldText").isMissingNode());
        assertTrue(schema.path("properties").path("newText").isMissingNode());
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
                .attributes(Map.of(ExecutionAttributes.CWD, "/ws-101")).build());
    }
}
