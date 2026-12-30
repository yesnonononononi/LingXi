package com.summit.lx.workflow.infrastructure.tools.file.edit;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.runtime.workspace.Workspace;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.lx.workflow.infrastructure.tools.file.FileEditRecorder;
import com.summit.lx.workflow.infrastructure.tools.file.read.ReadFileToolExecutor;
import com.summit.lx.workflow.infrastructure.tools.file.record.DefaultFileRecordManager;
import com.summit.lx.workflow.infrastructure.tools.file.record.FileRecord;
import com.summit.lx.workflow.infrastructure.tools.file.record.InMemoryFileRecordStore;
import com.summit.lx.workflow.infrastructure.tools.file.record.UnifiedDiffReplayer;
import com.summit.runtime.workspace.LocalWorkspace;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** 按字节核对落盘和回滚，避免只验证内存字符串却漏掉换行损坏。 */
class EditFileLineEndingRegressionTest {
    @TempDir Path root;
    private final ObjectMapper mapper = new ObjectMapper();
    private final DefaultFileRecordManager records = new DefaultFileRecordManager(new InMemoryFileRecordStore());
    private final EditFileToolExecutor editor = new EditFileToolExecutor(mapper, new FileEditRecorder(new EditDiffer(), records));

    @ParameterizedTest
    @MethodSource("editVariants")
    void multilineEditsKeepFileBytesAndCanBeRebuiltFromTheRecord(String type, String fileEnding, String argumentEnding) throws Exception {
        String prefix = "\uFEFF前言🙂" + fileEnding;
        String originalMatch = "  first" + fileEnding + "    second";
        String original = prefix + originalMatch + fileEnding + "尾部";
        String replacement = "  改动🙂\n    next\n";
        String converted = replacement.replace("\n", fileEnding);
        String expected = prefix + switch (type) {
            case "REPLACE" -> converted;
            case "DELETE" -> "";
            case "INSERT_BEFORE" -> converted + originalMatch;
            case "INSERT_AFTER" -> originalMatch + converted;
            default -> throw new AssertionError(type);
        } + fileEnding + "尾部";
        writeOriginal(original);

        ToolExecuteResult result = edit(type, "  first" + argumentEnding + "    second", replacement);

        assertTrue(result.isSuccess(), result.getToolOutput());
        assertBytes(expected);
        List<FileRecord> recorded = records.listRecords("line-ending-test");
        assertEquals(1, recorded.size());
        FileRecord record = recorded.getFirst();
        // 基线是编辑前原文；差异重放后是编辑后原文（重放按行拼接，换行统一为 \n，与差异口径一致）。
        assertEquals(original, record.baseline());
        assertEquals(expected.replace("\r\n", "\n"),
                UnifiedDiffReplayer.replay(record.baseline(), List.of(record.diff())).orElseThrow());
    }

    @ParameterizedTest
    @ValueSource(strings = {"REPLACE", "DELETE", "INSERT_BEFORE", "INSERT_AFTER"})
    void duplicatesAcrossLineEndingStylesAreRejected(String type) throws Exception {
        String original = "first\r\nsecond\n---\nfirst\nsecond";
        writeOriginal(original);
        ToolExecuteResult result = edit(type, "first\nsecond", "changed\n");
        assertFalse(result.isSuccess(), result.getToolOutput());
        assertTrue(result.getToolOutput().contains("matched multiple locations"), result.getToolOutput());
        assertBytes(original);
        assertTrue(records.listRecords("line-ending-test").isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"REPLACE", "DELETE", "INSERT_BEFORE", "INSERT_AFTER"})
    void overlappingMultilineMatchesAreRejected(String type) throws Exception {
        String original = "a\r\na\r\na";
        writeOriginal(original);
        ToolExecuteResult result = edit(type, "a\na", "changed");
        assertFalse(result.isSuccess(), result.getToolOutput());
        assertTrue(result.getToolOutput().contains("matched multiple locations"), result.getToolOutput());
        assertBytes(original);
        assertTrue(records.listRecords("line-ending-test").isEmpty());
    }

    @Test
    void lineRangeReadSelectsTheSameOneBasedLinesAsTheEditArguments() throws Exception {
        writeOriginal("header\r\nfirst\r\nsecond\r\ntail");
        ToolExecuteResult read = new ReadFileToolExecutor(mapper).execute(ToolExecution.builder().workspace(workspace())
                .args(mapper.writeValueAsString(Map.of("path", "demo.txt", "startLine", 2, "endLine", 3))).build());
        assertTrue(read.isSuccess(), read.getToolOutput());
        // 输出带 1 基行号：模型据此定位，再按同一口径的片段去改。
        assertEquals("2: first\n3: second", read.getToolOutput());

        ToolExecuteResult result = edit("REPLACE", "first\nsecond", "new\ntext");
        assertTrue(result.isSuccess(), result.getToolOutput());
        assertBytes("header\r\nnew\r\ntext\r\ntail");
    }

    @Test
    void mixedFileKeepsUneditedBytesAndUsesTheMatchedLineEnding() throws Exception {
        String original = "\uFEFF保留\r\n头🙂\nfirst\nsecond\r\ntail\nlast\r\n";
        writeOriginal(original);
        ToolExecuteResult result = edit("REPLACE", "first\r\nsecond", "new\r\ntext");
        assertTrue(result.isSuccess(), result.getToolOutput());
        assertBytes("\uFEFF保留\r\n头🙂\nnew\ntext\r\ntail\nlast\r\n");
    }

    @ParameterizedTest
    @ValueSource(strings = {"\n", "\r\n"})
    void singleLineMatchStillConvertsNewMultilineTextToCrlf(String argumentEnding) throws Exception {
        writeOriginal("first\r\nanchor\r\nlast");
        ToolExecuteResult result = edit("INSERT_AFTER", "anchor", argumentEnding + "new" + argumentEnding + "lines");
        assertTrue(result.isSuccess(), result.getToolOutput());
        assertBytes("first\r\nanchor\r\nnew\r\nlines\r\nlast");
    }

    @Test
    void finalLineWithoutTerminatorUsesThePreviousLineEnding() throws Exception {
        writeOriginal("first\r\nanchor");
        ToolExecuteResult result = edit("REPLACE", "anchor", "new\nlines");
        assertTrue(result.isSuccess(), result.getToolOutput());
        assertBytes("first\r\nnew\r\nlines");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "prefix"})
    void noExistingLineEndingKeepsIncomingText(String original) throws Exception {
        writeOriginal(original);
        ToolExecuteResult result = edit("INSERT_AFTER", original, "新建\r\n文件🙂");
        assertTrue(result.isSuccess(), result.getToolOutput());
        assertBytes(original + "新建\r\n文件🙂");
    }

    @ParameterizedTest
    @ValueSource(strings = {"value = \"ab\";\nnext", "value = 'a b';\nnext", "value — \"a b\";\nnext", "value = \"a b\";\rnext"})
    void nonLineEndingDifferencesRemainRejected(String match) throws Exception {
        String original = "value = \"a b\";\r\nnext";
        writeOriginal(original);
        ToolExecuteResult result = edit("REPLACE", match, "changed");
        assertFalse(result.isSuccess(), result.getToolOutput());
        assertBytes(original);
        assertTrue(records.listRecords("line-ending-test").isEmpty());
    }

    private void writeOriginal(String content) throws Exception {
        Files.write(root.resolve("demo.txt"), content.getBytes(StandardCharsets.UTF_8));
    }

    private void assertBytes(String expected) throws Exception {
        assertArrayEquals(expected.getBytes(StandardCharsets.UTF_8), Files.readAllBytes(root.resolve("demo.txt")));
    }

    private ToolExecuteResult edit(String type, String match, String replacement) throws Exception {
        return editor.execute(ToolExecution.builder().workspace(workspace()).executionId("line-ending-test").turnId("turn")
                .args(mapper.writeValueAsString(Map.of("path", "demo.txt",
                        "edits", List.of(Map.of("type", type, "oldText", match,
                                "anchor", match, "newText", replacement))))).build());
    }

    private Workspace workspace() {
        return new LocalWorkspace("line-ending-test", root.toString());
    }

    static Stream<Arguments> editVariants() {
        return Stream.of("REPLACE", "DELETE", "INSERT_BEFORE", "INSERT_AFTER").flatMap(type -> Stream.of(
                Arguments.of(type, "\r\n", "\n"), Arguments.of(type, "\n", "\r\n"),
                Arguments.of(type, "\r\n", "\r\n"), Arguments.of(type, "\n", "\n")));
    }
}

