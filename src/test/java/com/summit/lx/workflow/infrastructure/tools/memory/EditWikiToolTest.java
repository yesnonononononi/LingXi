package com.summit.lx.workflow.infrastructure.tools.memory;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.runtime.workspace.Workspace;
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

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class EditWikiToolTest {
    @TempDir
    Path project;
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void replacesInsertsAndDeletesInsideExistingWiki() throws Exception {
        Path wikiDir = Files.createDirectories(project.resolve(".lingxi/memory/wiki"));
        Files.writeString(wikiDir.resolve("模块.md"), "# 模块\n旧结论\n尾巴\n", StandardCharsets.UTF_8);

        ObjectProvider<MemoryWikiManager> provider = provider();
        EditWikiToolExecutor editor = editor(provider);
        MemoryWikiLoader loader = new MemoryWikiLoader(mapper, provider);
        Workspace workspace = new LocalWorkspace("project", project.toString());

        ToolExecuteResult replaced = execute(editor, workspace, Map.of(
                "wikiName", "模块.md", "edits", List.of(Map.of("op", "REPLACE", "oldText", "旧结论", "newText", "新结论"))));
        assertTrue(replaced.isSuccess(), replaced.getToolOutput());
        JsonNode receipt = mapper.readTree(replaced.getToolOutput());
        assertEquals("EDIT", receipt.path("mode").asText());
        assertFalse(receipt.path("created").asBoolean());
        // 局部修改同样登记差异，前端按 metadata 里的 fileEdit 定位，回执不带正文。
        assertTrue(replaced.getToolMetaData().containsKey("fileEdit"), replaced.getToolMetaData().toString());
        assertEquals("# 模块\n新结论\n尾巴\n", wiki(loader, workspace));

        ToolExecuteResult inserted = execute(editor, workspace, Map.of(
                "wikiName", "模块.md", "edits", List.of(Map.of("type", "INSERT_AFTER", "anchor", "新结论", "newText", "\n补充一行"))));
        assertTrue(inserted.isSuccess(), inserted.getToolOutput());
        assertEquals("# 模块\n新结论\n补充一行\n尾巴\n", wiki(loader, workspace));

        ToolExecuteResult deleted = execute(editor, workspace, Map.of(
                "wikiName", "模块.md", "edits", List.of(Map.of("type", "DELETE", "oldText", "补充一行\n"))));
        assertTrue(deleted.isSuccess(), deleted.getToolOutput());
        assertEquals("# 模块\n新结论\n尾巴\n", wiki(loader, workspace));

        // 单次多处原子修改
        ToolExecuteResult multi = execute(editor, workspace, Map.of(
                "wikiName", "模块.md", "edits", List.of(
                        Map.of("type", "REPLACE", "oldText", "新结论", "newText", "最终结论"),
                        Map.of("type", "INSERT_AFTER", "anchor", "尾巴\n", "newText", "结尾\n"))));
        assertTrue(multi.isSuccess(), multi.getToolOutput());
        assertEquals("# 模块\n最终结论\n尾巴\n结尾\n", wiki(loader, workspace));
    }

    @Test
    void ambiguousOrMissingFragmentFailsWithoutTouchingTheFile() throws Exception {
        Path wikiDir = Files.createDirectories(project.resolve(".lingxi/memory/wiki"));
        String original = "# 模块\n重复片段\n重复片段\n";
        Files.writeString(wikiDir.resolve("模块.md"), original, StandardCharsets.UTF_8);

        ObjectProvider<MemoryWikiManager> provider = provider();
        EditWikiToolExecutor editor = editor(provider);
        Workspace workspace = new LocalWorkspace("project", project.toString());

        for (Map<String, Object> badArgs : List.of(
                Map.of("wikiName", "模块.md", "edits", List.of(Map.of("type", "REPLACE", "oldText", "重复片段", "newText", "改一次"))),
                Map.of("wikiName", "模块.md", "edits", List.of(Map.of("type", "REPLACE", "oldText", "不存在的片段", "newText", "改一次"))),
                Map.of("wikiName", "模块.md", "edits", List.of(Map.of("oldText", "重复片段", "newText", "改一次"))),
                Map.of("wikiName", "模块.md", "edits", List.of(Map.of("type", "跳转"))),
                Map.of("wikiName", "模块.md", "edits", List.of()),
                Map.of("wikiName", "缺失.md", "edits", List.of(Map.of("type", "DELETE", "oldText", "重复片段"))))) {
            ToolExecuteResult rejected = execute(editor, workspace, badArgs);
            assertFalse(rejected.isSuccess(), badArgs.toString());
            assertEquals(original, Files.readString(wikiDir.resolve("模块.md"), StandardCharsets.UTF_8));
        }
    }

    @Test
    void rejectsUnboundWorkspaceAndKeepsWriteWikiForNewEntries() throws Exception {
        Files.createDirectories(project.resolve(".lingxi/memory/wiki"));
        ObjectProvider<MemoryWikiManager> provider = provider();
        EditWikiToolExecutor editor = editor(provider);
        Workspace workspace = new LocalWorkspace("project", project.toString());

        ToolExecuteResult unbound = editor.execute(ToolExecution.builder().workspace(workspace)
                .args(mapper.writeValueAsString(Map.of("wikiName", "a.md",
                        "edits", List.of(Map.of("type", "DELETE", "oldText", "x"))))).build());
        assertFalse(unbound.isSuccess());
        assertTrue(unbound.getToolOutput().contains("No project workspace is bound to this session"), unbound.getToolOutput());

        // 新建归 write_wiki：edit_wiki 只作用于已有篇目。
        ToolExecuteResult missing = execute(editor, workspace, Map.of(
                "wikiName", "新篇.md", "edits", List.of(Map.of("type", "INSERT_AFTER", "anchor", "x", "newText", "y"))));
        assertFalse(missing.isSuccess());
        assertTrue(missing.getToolOutput().contains("write_wiki"), missing.getToolOutput());
    }

    @Test
    void toolSchemaDeclaresEditToolAsSerialMutation() throws Exception {
        EditWikiToolExecutor editor = editor(provider());
        ToolDefinition<EditWikiToolExecutor> definition = AnnotatedToolTestDefinitions.create(EditWikiToolExecutor.class, editor);
        assertEquals(ToolCatalog.EDIT_WIKI, definition.name());
        assertEquals(ConcurrentPolicy.SERIAL, definition.concurrentPolicy());
        assertTrue(definition.hasSideEffects());
        JsonNode schema = mapper.readTree(definition.parametersJsonSchema());
        assertEquals("string", schema.path("properties").path("wikiName").path("type").asText());
        assertEquals("array", schema.path("properties").path("edits").path("type").asText());
        JsonNode itemProps = schema.path("properties").path("edits").path("items").path("properties");
        for (String field : List.of("op", "anchor", "oldText", "newText")) {
            assertEquals("string", itemProps.path(field).path("type").asText(), field);
        }
        // 整篇写入的字段留在 write_wiki：两个工具的 schema 各自闭合，不靠条件必填兜。
        assertTrue(schema.path("properties").path("content").isMissingNode());
    }

    private String wiki(MemoryWikiLoader loader, Workspace workspace) throws Exception {
        return execute(loader, workspace, Map.of("wikiName", "模块.md")).getToolOutput();
    }

    private EditWikiToolExecutor editor(ObjectProvider<MemoryWikiManager> provider) {
        FileEditRecorder recorder = mock(FileEditRecorder.class);
        when(recorder.record(any(), any())).thenAnswer(invocation ->
                new FileEditReport(invocation.getArgument(1), null, null));
        return new EditWikiToolExecutor(provider,
                new WikiWriteReportAssembler(mapper, TokenEstimatorTestSupport.charCount(), recorder));
    }

    @SuppressWarnings("unchecked")
    private ObjectProvider<MemoryWikiManager> provider() {
        MemorySettings settings = new MemorySettings();
        settings.getWiki().setMaxTokens(500);
        ObjectProvider<MemoryWikiManager> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenAnswer(
                invocation -> new MemoryWikiManager(".lingxi/memory/wiki", new MemoryWikiIndexCache(), settings));
        return provider;
    }

    private ToolExecuteResult execute(com.summit.core.tool.ToolExecutor executor, Workspace workspace,
                                      Map<String, Object> args) throws Exception {
        return executor.execute(ToolExecution.builder().workspace(workspace)
                .args(mapper.writeValueAsString(args))
                .attributes(Map.of(ExecutionAttributes.CWD, "/ws-101")).build());
    }
}
