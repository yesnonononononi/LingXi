package com.summit.lx.tools.baseTools.file.edit;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.lx.workflow.infrastructure.tools.file.FileEditRecorder;
import com.summit.lx.workflow.infrastructure.tools.file.edit.EditDiffer;
import com.summit.lx.workflow.infrastructure.tools.file.edit.EditFileToolExecutor;
import com.summit.lx.workflow.infrastructure.tools.file.record.DefaultFileRecordManager;
import com.summit.lx.workflow.infrastructure.tools.file.record.InMemoryFileRecordStore;
import com.summit.runtime.workspace.LocalWorkspace;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 参数闸门与建目录：这两处失效都不报错，只会让脏输入静默走到落盘。 */
class EditFileArgumentGuardTest {

    @TempDir
    Path root;

    private final ObjectMapper mapper = new ObjectMapper();
    private final EditFileToolExecutor editor = new EditFileToolExecutor(mapper,
            new FileEditRecorder(new EditDiffer(), new DefaultFileRecordManager(new InMemoryFileRecordStore())));

    @ParameterizedTest
    @MethodSource("rejectedArguments")
    void malformedArgumentsAreRejectedBeforeTouchingTheFile(String args, String hint) {
        ToolExecuteResult result = editor.execute(execution(args));

        assertFalse(result.isSuccess(), result.getToolOutput());
        assertTrue(result.getToolOutput().contains(hint), result.getToolOutput());
        assertFalse(Files.exists(root.resolve("demo.txt")));
    }

    /** 旧键名 type 走别名解析：长会话里的历史调用原样重放，不该因为改名而失败。 */
    @Test
    void deleteIsAllowedWithoutNewText() throws Exception {
        Path file = root.resolve("demo.txt");
        Files.writeString(file, "alpha\nbeta\n");

        ToolExecuteResult result = editor.execute(execution(
                "{\"path\":\"demo.txt\",\"edits\":[{\"type\":\"DELETE\",\"oldText\":\"alpha\"}]}"));

        assertTrue(result.isSuccess(), result.getToolOutput());
        assertFalse(Files.readString(file).contains("alpha"));
    }

    @Test
    void snakeCaseKeysFromModelAreAcceptedWithoutDroppingText() throws Exception {
        Path file = root.resolve("demo.txt");
        Files.writeString(file, "alpha\nbeta\n");

        ToolExecuteResult allSnake = editor.execute(execution(
                "{\"path\":\"demo.txt\",\"edits\":[{\"type\":\"REPLACE\",\"old_text\":\"alpha\",\"new_text\":\"ALPHA\"}]}"));
        assertTrue(allSnake.isSuccess(), allSnake.getToolOutput());

        ToolExecuteResult mixed = editor.execute(execution(
                "{\"path\":\"demo.txt\",\"edits\":[{\"type\":\"REPLACE\",\"oldText\":\"ALPHA\",\"new_text\":\"BETA\"}]}"));
        assertTrue(mixed.isSuccess(), mixed.getToolOutput());
        assertEquals("BETA\nbeta\n", Files.readString(file));
    }

    @Test
    void missingFileIsRejectedInsteadOfBeingCreated() throws Exception {
        // 新建归 write_file：edit_file 不能再把「路径打错」变成「悄悄建一个文件」。
        ToolExecuteResult result = editor.execute(execution(
                "{\"path\":\"nested/deep/demo.txt\",\"edits\":[{\"type\":\"INSERT_AFTER\",\"anchor\":\"\",\"newText\":\"新建\"}]}"));

        assertFalse(result.isSuccess(), result.getToolOutput());
        assertTrue(result.getToolOutput().contains("write_file"), result.getToolOutput());
        assertFalse(Files.exists(root.resolve("nested/deep/demo.txt")));
    }

    @Test
    void omittedOpIsInferredFromFieldCombination() throws Exception {
        // op 能被字段组合唯一确定时不必让模型复述：带 newText 是替换，只给 oldText 是删除。
        Path file = root.resolve("demo.txt");
        Files.writeString(file, "alpha\nbeta\n");

        ToolExecuteResult replace = editor.execute(execution(
                "{\"path\":\"demo.txt\",\"edits\":[{\"oldText\":\"alpha\",\"newText\":\"ALPHA\"}]}"));
        assertTrue(replace.isSuccess(), replace.getToolOutput());

        ToolExecuteResult delete = editor.execute(execution(
                "{\"path\":\"demo.txt\",\"edits\":[{\"oldText\":\"ALPHA\\n\"}]}"));
        assertTrue(delete.isSuccess(), delete.getToolOutput());
        assertEquals("beta\n", Files.readString(file));
    }

    @Test
    void insertionWithoutOpAsksForDirection() throws Exception {
        // 方向推不出来：anchor 加 newText 落在锚点前后都说得通，只能让调用方点名。
        Path file = root.resolve("demo.txt");
        Files.writeString(file, "alpha\n");

        ToolExecuteResult result = editor.execute(execution(
                "{\"path\":\"demo.txt\",\"edits\":[{\"anchor\":\"alpha\",\"newText\":\"tail\"}]}"));

        assertFalse(result.isSuccess(), result.getToolOutput());
        assertTrue(result.getToolOutput().contains("INSERT_BEFORE"), result.getToolOutput());
        assertTrue(result.getToolOutput().contains("INSERT_AFTER"), result.getToolOutput());
        assertEquals("alpha\n", Files.readString(file));
    }

    @Test
    void anchorAndOldTextTogetherIsRejectedAsAmbiguous() throws Exception {
        // 两种定位方式同时出现说明意图没写完，静默取其中一个会把改动落到错误位置。
        Path file = root.resolve("demo.txt");
        Files.writeString(file, "alpha\n");

        ToolExecuteResult result = editor.execute(execution(
                "{\"path\":\"demo.txt\",\"edits\":[{\"oldText\":\"alpha\",\"anchor\":\"alpha\",\"newText\":\"x\"}]}"));

        assertFalse(result.isSuccess(), result.getToolOutput());
        assertTrue(result.getToolOutput().contains("anchor"), result.getToolOutput());
        assertEquals("alpha\n", Files.readString(file));
    }

    static Stream<Arguments> rejectedArguments() {
        return Stream.of(
                Arguments.of("null", "Edit file arguments cannot be empty"),
                Arguments.of("{\"edits\":[{\"op\":\"REPLACE\"}]}", "File path to edit cannot be empty"),
                Arguments.of("{\"path\":\"demo.txt\"}", "edits cannot be empty"),
                Arguments.of("{\"path\":\"demo.txt\",\"edits\":[]}", "edits cannot be empty"),
                Arguments.of("{\"path\":\"demo.txt\",\"edits\":[{\"op\":\" \"}]}", "op cannot be empty"),
                Arguments.of("{\"path\":\"demo.txt\",\"edits\":[{\"op\":\"REPLACE\",\"oldText\":\"a\"}]}", "newText is required"));
    }

    private ToolExecution execution(String args) {
        return ToolExecution.builder()
                .workspace(new LocalWorkspace("argument-guard", root.toString()))
                .executionId("argument-guard")
                .turnId("turn")
                .args(args)
                .build();
    }
}
