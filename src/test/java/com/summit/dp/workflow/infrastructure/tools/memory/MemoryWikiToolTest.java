package com.summit.dp.workflow.infrastructure.tools.memory;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.runtime.workspace.*;
import com.summit.core.tool.ConcurrentPolicy;
import com.summit.core.tool.ToolDefinition;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.dp.execution.ExecutionAttributes;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.tools.application.port.ToolCatalog;
import com.summit.dp.user_configs.application.service.SettingsProvider;
import com.summit.dp.user_configs.application.vo.SettingsView;
import com.summit.dp.workflow.infrastructure.memory.MemorySettings;
import com.summit.dp.workflow.infrastructure.tools.config.AnnotatedToolTestDefinitions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.test.context.support.TestPropertySourceUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class MemoryWikiToolTest {
    @TempDir Path temporary;
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void springCreatesAnIndependentIndexForEveryCallAndUsesDedicatedDirectoryConfiguration() throws Exception {
        Path firstRoot = Files.createDirectories(temporary.resolve("first"));
        Path secondRoot = Files.createDirectories(temporary.resolve("second"));
        write(firstRoot, "knowledge/shared.md", "项目甲");
        write(secondRoot, "knowledge/shared.md", "项目乙");
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            TestPropertySourceUtils.addInlinedPropertiesToEnvironment(context,
                    "lingxi.memory.wiki.relative-location=knowledge",
                    "lingxi.memory.project.relative-location=.lingxi/memory/consistent/memory.md");
            context.registerBean(ObjectMapper.class, () -> new ObjectMapper());
            // wiki 目录与容量缺省由 MemorySettings 提供；设置行读取入口给一个空实现，容量回落 yaml 缺省。
            context.registerBean(MemorySettings.class, () -> {
                MemorySettings settings = new MemorySettings();
                settings.getWiki().setRelativeLocation("knowledge");
                return settings;
            });
            context.registerBean(SettingsProvider.class, () -> Optional::<SettingsView>empty);
            context.register(MemoryWikiIndexCache.class, MemoryWikiManager.class, MemoryWikiLoader.class);
            context.refresh();

            MemoryWikiManager firstManager = context.getBean(MemoryWikiManager.class);
            MemoryWikiManager secondManager = context.getBean(MemoryWikiManager.class);
            assertNotSame(firstManager, secondManager);
            firstManager.loadWikis(workspace(firstRoot));
            secondManager.loadWikis(workspace(secondRoot));
            assertEquals("项目甲", firstManager.findWikiDetail("shared.md"));
            assertEquals("项目乙", secondManager.findWikiDetail("shared.md"));

            MemoryWikiLoader loader = context.getBean(MemoryWikiLoader.class);
            assertSame(loader, context.getBean(MemoryWikiLoader.class));
            assertEquals("项目甲", read(loader, workspace(firstRoot), "shared.md").getToolOutput());
            assertEquals("项目乙", read(loader, workspace(secondRoot), "shared.md").getToolOutput());
            write(firstRoot, "knowledge/shared.md", "更新后的项目甲");
            assertEquals("更新后的项目甲", read(loader, workspace(firstRoot), "shared.md").getToolOutput());
        }
    }

    @Test
    void overlappingCallsKeepTheirOwnIndexesAfterBothProjectsHaveLoaded() throws Exception {
        Path firstRoot = Files.createDirectories(temporary.resolve("first"));
        Path secondRoot = Files.createDirectories(temporary.resolve("second"));
        write(firstRoot, ".lingxi/wikis/shared.md", "项目甲");
        write(secondRoot, ".lingxi/wikis/shared.md", "项目乙");
        CyclicBarrier loaded = new CyclicBarrier(2);
        List<MemoryWikiManager> created = new ArrayList<>();
        ObjectProvider<MemoryWikiManager> provider = provider();
        when(provider.getObject()).thenAnswer(invocation -> {
            MemoryWikiManager manager = new MemoryWikiManager(".lingxi/wikis", new MemoryWikiIndexCache()) {
                @Override
                public void loadWikis(Workspace workspace) throws IOException {
                    super.loadWikis(workspace);
                    try {
                        loaded.await(5, TimeUnit.SECONDS);
                    } catch (Exception error) {
                        throw new IOException("并发加载未在规定时间内完成", error);
                    }
                }
            };
            synchronized (created) { created.add(manager); }
            return manager;
        });
        MemoryWikiLoader loader = new MemoryWikiLoader(mapper, provider);
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            List<Callable<ToolExecuteResult>> calls = List.of(
                    () -> read(loader, workspace(firstRoot), "shared.md"),
                    () -> read(loader, workspace(secondRoot), "shared.md"));
            List<Future<ToolExecuteResult>> results = executor.invokeAll(calls, 10, TimeUnit.SECONDS);
            assertEquals("项目甲", results.get(0).get().getToolOutput());
            assertEquals("项目乙", results.get(1).get().getToolOutput());
        }
        verify(provider, times(2)).getObject();
        assertEquals(2, created.size());
        assertNotSame(created.get(0), created.get(1));
    }

    @Test
    void catalogKeepsNestedDuplicateNamesAndOnlyReadsIndexedMarkdown() throws Exception {
        write(temporary, ".lingxi/wikis/z.md", "根目录");
        write(temporary, ".lingxi/wikis/a/same.md", "甲正文");
        write(temporary, ".lingxi/wikis/b/same.md", "乙正文");
        write(temporary, ".lingxi/wikis/ignored.txt", "非 wiki");
        write(temporary, ".lingxi/wikis/empty.md", "");
        MemoryWikiLoader loader = loader(".lingxi/wikis");
        Workspace workspace = workspace(temporary);

        ToolExecuteResult catalog = execute(loader, workspace, "{}");
        assertTrue(catalog.isSuccess(), catalog.getToolOutput());
        JsonNode listing = mapper.readTree(catalog.getToolOutput());
        assertEquals(4, listing.path("total").asInt());
        assertEquals(4, listing.path("returned").asInt());
        assertEquals(List.of("a/same.md", "b/same.md", "empty.md", "z.md"), names(listing));
        assertEquals("甲正文", read(loader, workspace, "a/same.md").getToolOutput());
        assertEquals("乙正文", read(loader, workspace, "b/same.md").getToolOutput());
        ToolExecuteResult empty = read(loader, workspace, "empty.md");
        assertTrue(empty.isSuccess());
        assertEquals("", empty.getToolOutput());
        for (String name : List.of("same.md", "ignored.txt", "../secret.md", "missing.md")) {
            assertFalse(read(loader, workspace, name).isSuccess(), name);
        }
    }

    @Test
    void catalogEnvelopeShowsTheTruncationInsteadOfSilentlyDroppingEntries() throws Exception {
        for (int index = 0; index < 35; index++) {
            write(temporary, ".lingxi/wikis/module-%02d.md".formatted(index), "正文 " + index);
        }
        ToolExecuteResult catalog = execute(loader(".lingxi/wikis"), workspace(temporary), "{}");
        assertTrue(catalog.isSuccess(), catalog.getToolOutput());
        JsonNode listing = mapper.readTree(catalog.getToolOutput());
        assertEquals(35, listing.path("total").asInt());
        assertEquals(MemorySettings.DEFAULT_WIKI_MAX_ENTRIES, listing.path("returned").asInt());
        assertEquals(MemorySettings.DEFAULT_WIKI_MAX_ENTRIES, listing.path("wikis").size());
        assertEquals("module-00.md", listing.path("wikis").get(0).asText());
        assertEquals("module-29.md", listing.path("wikis").get(MemorySettings.DEFAULT_WIKI_MAX_ENTRIES - 1).asText());
        assertFalse(catalog.getToolOutput().contains("module-30.md"));
        assertTrue(catalog.getToolOutput().length() <= MemoryWikiLimits.MAX_CATALOG_CHARS);
        assertTrue(listing.path("mergeReminder").asText().contains("35"),
                listing.path("mergeReminder").asText());
    }

    @Test
    void catalogDetectsSimilarNamesAndOmitsReminderWhenClean() throws Exception {
        write(temporary, ".lingxi/wikis/a.md", "单字名称不误报");
        write(temporary, ".lingxi/wikis/ab.md", "单字前缀不误报");
        write(temporary, ".lingxi/wikis/独立模块.md", "无重复");

        MemoryWikiLoader loader = loader(".lingxi/wikis");
        Workspace workspace = workspace(temporary);
        JsonNode clean = mapper.readTree(execute(loader, workspace, "{}").getToolOutput());
        assertTrue(clean.path("mergeReminder").isMissingNode(), clean.toString());

        write(temporary, ".lingxi/wikis/会话Token审计.md", "正文一");
        write(temporary, ".lingxi/wikis/会话 token 审计面板.md", "正文二");
        ToolExecuteResult dirtyResult = execute(loader, workspace, "{}");
        assertTrue(dirtyResult.isSuccess());
        assertTrue(dirtyResult.getToolOutput().length() <= MemoryWikiLimits.MAX_CATALOG_CHARS);
        JsonNode dirty = mapper.readTree(dirtyResult.getToolOutput());
        String reminder = dirty.path("mergeReminder").asText();
        assertTrue(reminder.contains("会话Token审计.md"), reminder);
        assertTrue(reminder.contains("会话 token 审计面板.md"), reminder);
        assertTrue(reminder.contains("write_wiki"), reminder);
    }

    @Test
    void missingDirectoryBecomesReadableImmediatelyOnceWikiIsCreated() throws Exception {
        MemoryWikiLoader loader = loader(".lingxi/wikis");
        Workspace workspace = workspace(temporary);
        JsonNode listing = mapper.readTree(execute(loader, workspace, "{}").getToolOutput());
        assertEquals(0, listing.path("total").asInt());
        assertEquals(0, listing.path("returned").asInt());
        assertEquals(0, listing.path("wikis").size());
        assertFalse(Files.exists(temporary.resolve(".lingxi")));
        write(temporary, ".lingxi/wikis/new.md", "新 wiki");
        assertEquals("新 wiki", read(loader, workspace, "new.md").getToolOutput());
        JsonNode reloaded = mapper.readTree(execute(loader, workspace, "{}").getToolOutput());
        assertEquals(1, reloaded.path("total").asInt());
        assertEquals(List.of("new.md"), names(reloaded));
    }

    @Test
    void bridgeDenialIsAnErrorEvenWhenTheHostCanReadTheFile() throws Exception {
        Path document = write(temporary, ".lingxi/wikis/secret.md", "宿主可读的正文");
        WorkspaceFiles files = mock(WorkspaceFiles.class);
        when(files.readString(document.toRealPath(), StandardCharsets.UTF_8)).thenThrow(new IOException("沙箱拒绝读取"));
        Workspace workspace = workspace(temporary);
        WorkspaceBridge bridge = mock(WorkspaceBridge.class);
        when(bridge.files()).thenReturn(files);
        when(workspace.bridge()).thenReturn(bridge);

        ToolExecuteResult result = read(loader(".lingxi/wikis"), workspace, "secret.md");
        assertFalse(result.isSuccess());
        assertTrue(result.getToolOutput().contains("沙箱拒绝读取"));
        verify(files).readString(document.toRealPath(), StandardCharsets.UTF_8);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "null", "[]", "42", "\"text\"", "broken", "{\"wikiName\":42}", "{\"unknown\":1}"})
    void malformedArgumentsFallBackToTheCatalogInsteadOfFailingTheRound(String arguments) throws Exception {
        write(temporary, ".lingxi/wikis/alpha.md", "甲正文");
        ToolExecuteResult result = execute(loader(".lingxi/wikis"), workspace(temporary), arguments);
        assertTrue(result.isSuccess(), () -> arguments + " -> " + result.getToolOutput());
        JsonNode listing = mapper.readTree(result.getToolOutput());
        assertEquals(1, listing.path("total").asInt());
        assertEquals(1, listing.path("returned").asInt());
        assertEquals(List.of("alpha.md"), names(listing));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"wikiName\":\"\"}", "{\"wikiName\":\"   \"}"})
    void anExplicitlyEmptyWikiNameIsStillRejectedSoOmissionStaysDistinct(String arguments) throws Exception {
        write(temporary, ".lingxi/wikis/alpha.md", "甲正文");
        ToolExecuteResult result = execute(loader(".lingxi/wikis"), workspace(temporary), arguments);
        assertFalse(result.isSuccess());
        assertTrue(result.getToolOutput().contains("wikiName must not be blank"), result.getToolOutput());
    }

    @Test
    void absentOrRelativeWorkspaceNeverFallsBackToTheProcessDirectory() {
        ToolExecuteResult absent = execute(loader(".lingxi/wikis"), null, "{}");
        assertFalse(absent.isSuccess());
        assertTrue(absent.getToolOutput().contains("读取记忆 wiki 需要绑定项目工作目录"), absent.getToolOutput());
        ToolExecuteResult relative = execute(loader(".lingxi/wikis"), workspace(Path.of("relative-project")), "{}");
        assertFalse(relative.isSuccess());
        assertTrue(relative.getToolOutput().contains("必须是绝对路径"), relative.getToolOutput());
    }

    @Test
    void wikiNamesThatResolveOutsideTheWikiRootAreRejectedWithTheOrdinaryLookupError() throws Exception {
        write(temporary, ".lingxi/wikis/inside.md", "项目内正文");
        write(temporary, "secret.md", "项目外正文");
        MemoryWikiLoader loader = loader(".lingxi/wikis");
        Workspace workspace = workspace(temporary);
        for (String name : List.of("../secret.md", ".lingxi/wikis/inside.md", "inside.md/../../secret.md", "./inside.md")) {
            ToolExecuteResult result = read(loader, workspace, name);
            assertFalse(result.isSuccess(), name);
            assertTrue(result.getToolOutput().contains("Memory wiki not found"), name + " -> " + result.getToolOutput());
        }
        assertEquals("项目内正文", read(loader, workspace, "inside.md").getToolOutput());
    }

    @Test
    void aFrameworkFallbackWorkspaceWithoutABusinessBindingCannotExposeProjectMemory() throws Exception {
        write(temporary, ".lingxi/wikis/host.md", "不属于当前会话的项目记忆");
        MemoryWikiLoader loader = loader(".lingxi/wikis");
        Workspace fallback = workspace(temporary);
        assertEquals("不属于当前会话的项目记忆", read(loader, fallback, "host.md").getToolOutput());

        ToolExecuteResult result = loader.execute(ToolExecution.builder().workspace(fallback).args("{}").build());
        assertFalse(result.isSuccess());
        assertTrue(result.getToolOutput().contains("No project workspace is bound to this session"));
        verify(fallback, times(1)).resolve(anyString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", ".", "../outside", ".lingxi/../../outside"})
    void invalidDirectoryConfigurationsAreRejected(String directory) {
        assertThrows(ClientException.class, () -> new MemoryWikiManager(directory, new MemoryWikiIndexCache())
                .loadWikis(workspace(temporary)));
    }

    @Test
    void absoluteDirectoryAndTheOldMemoryFileSettingCannotBeUsedAsAWikiDirectory() throws Exception {
        Path file = write(temporary, ".lingxi/memory/consistent/memory.md", "长期记忆");
        assertThrows(ClientException.class, () -> new MemoryWikiManager(file.toString(), new MemoryWikiIndexCache())
                .loadWikis(workspace(temporary)));
        assertThrows(ClientException.class, () -> new MemoryWikiManager(".lingxi/memory/consistent/memory.md",
                new MemoryWikiIndexCache()).loadWikis(workspace(temporary)));
    }

    @Test
    void toolSchemaAllowsDiscoveryAndRegistersTheReaderAsReadOnly() throws Exception {
        MemoryWikiLoader loader = loader(".lingxi/wikis");
        ToolDefinition<MemoryWikiLoader> definition = AnnotatedToolTestDefinitions.create(MemoryWikiLoader.class, loader);
        assertEquals(ToolCatalog.LOAD_MEMORY, definition.name());
        assertSame(loader, definition.executor());
        assertEquals(ConcurrentPolicy.CONCURRENT, definition.concurrentPolicy());
        assertFalse(definition.hasSideEffects());
        assertTrue(definition.readOnly());
        JsonNode schema = mapper.readTree(definition.parametersJsonSchema());
        assertEquals("string", schema.path("properties").path("wikiName").path("type").asText());
        assertTrue(schema.path("required").isMissingNode() || schema.path("required").isEmpty());
        String wikiNameDescription = schema.path("properties").path("wikiName").path("description").asText();
        assertTrue(wikiNameDescription.contains("relative to the wiki root"), wikiNameDescription);
        assertTrue(wikiNameDescription.contains("memory-system.md"), wikiNameDescription);
        assertTrue(wikiNameDescription.contains("do not include the .lingxi/memory/wiki prefix"), wikiNameDescription);
        assertTrue(wikiNameDescription.contains("omit to list the catalog"), wikiNameDescription);
        assertTrue(definition.description().contains("total"), definition.description());
        assertTrue(definition.description().contains("returned"), definition.description());
        assertFalse(definition.description().contains("最多 30 条目录"), definition.description());
        assertEquals("integer", schema.path("properties").path("startLine").path("type").asText());
        assertEquals("integer", schema.path("properties").path("endLine").path("type").asText());
    }

    @Test
    void lineRangeParametersReadSlicesAndValidateBounds() throws Exception {
        write(temporary, ".lingxi/wikis/ranged.md", "第一行\n第二行\n第三行\n第四行\n第五行");
        MemoryWikiLoader loader = loader(".lingxi/wikis");
        Workspace workspace = workspace(temporary);

        ToolExecuteResult middle = execute(loader, workspace,
                "{\"wikiName\":\"ranged.md\",\"startLine\":2,\"endLine\":4}");
        assertTrue(middle.isSuccess(), middle.getToolOutput());
        assertEquals("2: 第二行\n3: 第三行\n4: 第四行\n\n[5 total lines, showing L2-4; pass startLine=5 to read remaining lines]",
                middle.getToolOutput());

        ToolExecuteResult tail = execute(loader, workspace,
                "{\"wikiName\":\"ranged.md\",\"startLine\":4}");
        assertTrue(tail.isSuccess(), tail.getToolOutput());
        assertEquals("4: 第四行\n5: 第五行", tail.getToolOutput());

        ToolExecuteResult head = execute(loader, workspace,
                "{\"wikiName\":\"ranged.md\",\"endLine\":2}");
        assertTrue(head.isSuccess(), head.getToolOutput());
        assertEquals("1: 第一行\n2: 第二行\n\n[5 total lines, showing L1-2; pass startLine=3 to read remaining lines]",
                head.getToolOutput());

        ToolExecuteResult clamped = execute(loader, workspace,
                "{\"wikiName\":\"ranged.md\",\"startLine\":4,\"endLine\":99}");
        assertTrue(clamped.isSuccess(), clamped.getToolOutput());
        assertEquals("4: 第四行\n5: 第五行", clamped.getToolOutput());

        assertFalse(execute(loader, workspace, "{\"wikiName\":\"ranged.md\",\"startLine\":0}").isSuccess());
        assertFalse(execute(loader, workspace, "{\"wikiName\":\"ranged.md\",\"startLine\":4,\"endLine\":2}").isSuccess());
        assertFalse(execute(loader, workspace, "{\"wikiName\":\"ranged.md\",\"startLine\":6}").isSuccess());
    }

    @Test
    void longWikiWithoutRangeReturnsHeadWithContinuationHintAndCanBeReadThrough() throws Exception {
        StringBuilder body = new StringBuilder();
        for (int line = 1; line <= 120; line++) {
            if (line > 1) body.append('\n');
            body.append("第").append(line).append("行：").append("内容".repeat(30));
        }
        write(temporary, ".lingxi/wikis/long.md", body.toString());
        MemoryWikiLoader loader = loader(".lingxi/wikis");
        Workspace workspace = workspace(temporary);

        ToolExecuteResult first = read(loader, workspace, "long.md");
        assertTrue(first.isSuccess(), first.getToolOutput());
        assertTrue(first.getToolOutput().startsWith("1: 第1行："));
        assertTrue(first.getToolOutput().contains("pass startLine="));
        assertFalse(first.getToolOutput().contains("第120行："));

        String hint = first.getToolOutput();
        int marker = hint.indexOf("startLine=");
        int nextStart = Integer.parseInt(hint.substring(marker + "startLine=".length()).replaceAll("^(\\d+).*", "$1"));
        ToolExecuteResult second = execute(loader, workspace,
                "{\"wikiName\":\"long.md\",\"startLine\":" + nextStart + ",\"endLine\":120}");
        assertTrue(second.isSuccess(), second.getToolOutput());
        assertTrue(second.getToolOutput().startsWith(nextStart + ": 第" + nextStart + "行："));
        assertTrue(second.getToolOutput().contains("120: 第120行："));
    }

    private List<String> names(JsonNode listing) {
        List<String> names = new ArrayList<>();
        listing.path("wikis").forEach(node -> names.add(node.asText()));
        return names;
    }

    private MemoryWikiLoader loader(String directory) {
        ObjectProvider<MemoryWikiManager> provider = provider();
        MemoryWikiIndexCache indexes = new MemoryWikiIndexCache();
        when(provider.getObject()).thenAnswer(invocation -> new MemoryWikiManager(directory, indexes));
        return new MemoryWikiLoader(mapper, provider);
    }

    @SuppressWarnings("unchecked")
    private ObjectProvider<MemoryWikiManager> provider() {
        return mock(ObjectProvider.class);
    }

    private Workspace workspace(Path root) {
        Workspace workspace = mock(Workspace.class);
        when(workspace.workDir()).thenReturn(root.toString());
        when(workspace.resolve(anyString())).thenAnswer(invocation -> root.resolve((String) invocation.getArgument(0)));
        when(workspace.bridge()).thenReturn(new LocalWorkspaceBridge(ShellType.POWERSHELL));
        return workspace;
    }

    private Path write(Path root, String relative, String text) throws IOException {
        Path path = root.resolve(relative);
        Files.createDirectories(path.getParent());
        return Files.writeString(path, text, StandardCharsets.UTF_8);
    }

    private ToolExecuteResult read(MemoryWikiLoader loader, Workspace workspace, String name) throws IOException {
        return execute(loader, workspace, mapper.writeValueAsString(Map.of("wikiName", name)));
    }

    private ToolExecuteResult execute(MemoryWikiLoader loader, Workspace workspace, String arguments) {
        return loader.execute(ToolExecution.builder().workspace(workspace).args(arguments)
                .attributes(Map.of(ExecutionAttributes.CWD, "/ws-123")).build());
    }
}
