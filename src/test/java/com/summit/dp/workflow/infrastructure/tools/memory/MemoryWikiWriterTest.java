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
import com.summit.dp.workflow.infrastructure.memory.CompactModelClient;
import com.summit.dp.workflow.infrastructure.memory.MemoryCompactionService;
import com.summit.dp.workflow.infrastructure.memory.MemorySettings;
import com.summit.dp.workflow.infrastructure.tools.config.AnnotatedToolTestDefinitions;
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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class MemoryWikiWriterTest {
    @TempDir
    Path project;
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void supportsCreateOverrideAppendAndRefreshesIndexImmediately() throws Exception {
        MemoryWikiIndexCache indexes = new MemoryWikiIndexCache();
        ObjectProvider<MemoryWikiManager> provider = provider(".lingxi/memory/wiki", indexes, 500);
        MemoryWikiWriter writer = new MemoryWikiWriter(mapper, provider, compactionService(500));
        MemoryWikiLoader loader = new MemoryWikiLoader(mapper, provider);
        MemoryWikiSearchTool search = new MemoryWikiSearchTool(mapper, provider);
        Workspace workspace = new LocalWorkspace("project", project.toString());

        ToolExecuteResult created = execute(writer, workspace,
                "{\"wikiName\":\"子域/新模块.md\",\"mode\":\"CREATE\",\"content\":\"# 新模块\\n第一行\"}");
        assertTrue(created.isSuccess(), created.getToolOutput());
        JsonNode createdJson = mapper.readTree(created.getToolOutput());
        assertEquals("子域/新模块.md", createdJson.path("wikiName").asText());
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
        for (int i = 0; i < MemoryWikiLimits.MAX_ENTRIES; i++) {
            Files.writeString(wikiDir.resolve("module-%02d.md".formatted(i)), "旧模块", StandardCharsets.UTF_8);
        }
        Files.writeString(wikiDir.resolve("Token审计.md"), "已有审计模块", StandardCharsets.UTF_8);

        MemoryWikiIndexCache indexes = new MemoryWikiIndexCache();
        ObjectProvider<MemoryWikiManager> provider = provider(".lingxi/memory/wiki", indexes, 20);
        CompactModelClient compactClient = mock(CompactModelClient.class);
        when(compactClient.chat(anyString(), anyString())).thenReturn(java.util.Optional.empty());
        MemoryWikiWriter writer = new MemoryWikiWriter(mapper, provider, compactionService(20, compactClient));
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
        assertTrue(warnings.stream().anyMatch(w -> w.contains("单篇 wiki 超限提醒")), warnings.toString());
        assertTrue(warnings.stream().anyMatch(w -> w.contains("wiki 目录超限提醒")), warnings.toString());
        assertTrue(warnings.stream().anyMatch(w -> w.contains("疑似重名 wiki 提醒") && w.contains("Token审计.md")),
                warnings.toString());
        assertEquals(longBody, Files.readString(wikiDir.resolve("Token 审计面板.md"), StandardCharsets.UTF_8));
        // 超限最多发起 1 次精简请求，失败不再重试。
        verify(compactClient, times(1)).chat(anyString(), anyString());
    }

    @Test
    void overLimitWikiTriggersAtMostOneCompactionAndAcceptsValidShortenedResult() throws Exception {
        Path wikiDir = Files.createDirectories(project.resolve(".lingxi/memory/wiki"));
        MemoryWikiIndexCache indexes = new MemoryWikiIndexCache();
        ObjectProvider<MemoryWikiManager> provider = provider(".lingxi/memory/wiki", indexes, 30);
        CompactModelClient compactClient = mock(CompactModelClient.class);
        // 返回仍超过 30 token 但符合精简护栏（比原文短且 >=25%）的正文：只调 1 次，不再二次精简。
        String shortened = "精简后依然超过三十字符限制但已合并去重的一段核心模块结论文本内容";
        when(compactClient.chat(anyString(), anyString())).thenReturn(java.util.Optional.of(shortened));
        MemoryWikiWriter writer = new MemoryWikiWriter(mapper, provider, compactionService(30, compactClient));
        Workspace workspace = new LocalWorkspace("project", project.toString());

        String longBody = "这是一段包含重复细节的项目模块说明正文，写得很长以超过三十个字符的限制。".repeat(2);
        ToolExecuteResult result = execute(writer, workspace, mapper.writeValueAsString(Map.of(
                "wikiName", "精简模块.md",
                "mode", "CREATE",
                "content", longBody)));
        assertTrue(result.isSuccess(), result.getToolOutput());
        verify(compactClient, times(1)).chat(anyString(), anyString());
        assertEquals(shortened,
                Files.readString(wikiDir.resolve("精简模块.md"), StandardCharsets.UTF_8));
        assertTrue(Files.isRegularFile(project.resolve(".lingxi/memory/.backup/精简模块.md.bak")));
        assertTrue(mapper.readTree(result.getToolOutput()).path("warnings").toString().contains("单篇 wiki 超限提醒"));
    }

    @Test
    void rejectsInvalidPathsModesAndUnboundWorkspace() throws Exception {
        Path wikiDir = Files.createDirectories(project.resolve(".lingxi/memory/wiki"));
        Files.writeString(wikiDir.resolve("existing.md"), "已有", StandardCharsets.UTF_8);

        MemoryWikiIndexCache indexes = new MemoryWikiIndexCache();
        ObjectProvider<MemoryWikiManager> provider = provider(".lingxi/memory/wiki", indexes, 500);
        MemoryWikiWriter writer = new MemoryWikiWriter(mapper, provider, compactionService(500));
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
                "{\"wikiName\":\"existing.md\",\"mode\":\"DELETE\",\"content\":\"x\"}")) {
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
        MemoryWikiWriter writer = new MemoryWikiWriter(mapper, provider, compactionService(500));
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
        MemoryWikiWriter writer = new MemoryWikiWriter(mapper, provider, compactionService(500));
        ToolDefinition<MemoryWikiWriter> definition = AnnotatedToolTestDefinitions.create(MemoryWikiWriter.class, writer);
        assertEquals(ToolCatalog.WRITE_WIKI, definition.name());
        assertEquals(ConcurrentPolicy.SERIAL_MUTATION, definition.concurrentPolicy());
        JsonNode schema = mapper.readTree(definition.parametersJsonSchema());
        assertEquals("string", schema.path("properties").path("wikiName").path("type").asText());
        assertEquals("string", schema.path("properties").path("content").path("type").asText());
        assertEquals("string", schema.path("properties").path("mode").path("type").asText());
    }

    private MemoryCompactionService compactionService(int maxTokens) {
        CompactModelClient compactClient = mock(CompactModelClient.class);
        when(compactClient.chat(anyString(), anyString())).thenReturn(java.util.Optional.empty());
        return compactionService(maxTokens, compactClient);
    }

    private MemoryCompactionService compactionService(int maxTokens, CompactModelClient compactClient) {
        MemorySettings settings = new MemorySettings();
        settings.getUser().setMaxTokens(maxTokens);
        settings.getWiki().setMaxTokens(maxTokens);
        return new MemoryCompactionService(compactClient, TokenEstimatorTestSupport.charCount(), settings);
    }

    @SuppressWarnings("unchecked")
    private ObjectProvider<MemoryWikiManager> provider(String relativeLocation, MemoryWikiIndexCache indexes, int maxTokens) {
        ObjectProvider<MemoryWikiManager> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenAnswer(invocation -> new MemoryWikiManager(relativeLocation, indexes, maxTokens));
        return provider;
    }

    private ToolExecuteResult execute(com.summit.core.tool.ToolExecutor executor, Workspace workspace, String args) {
        return executor.execute(ToolExecution.builder().workspace(workspace).args(args)
                .attributes(Map.of(ExecutionAttributes.WORKSPACE_ID, "101")).build());
    }
}
