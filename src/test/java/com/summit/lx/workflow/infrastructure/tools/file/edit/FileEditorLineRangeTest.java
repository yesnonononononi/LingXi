package com.summit.lx.workflow.infrastructure.tools.file.edit;

import com.summit.lx.workflow.infrastructure.tools.arguments.EditOperation;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 编辑行号区间：0 表示该侧不存在，四种编辑类型必须正交 —— REPLACE 双侧、DELETE 只有旧侧、
 * INSERT 只有新侧、新建文件只有从第 1 行起的新侧。
 */
class FileEditorLineRangeTest {

    @Test
    void replaceWithinSingleLineCoversOneLineOnBothSides() {
        FileEditorResult.ContentInfo info = edit(replace("beta", "BETA"), "alpha\nbeta\n");

        assertEquals(2, info.ranges().getFirst().oldStartLine());
        assertEquals(2, info.ranges().getFirst().oldEndLine());
        assertEquals(2, info.ranges().getFirst().newStartLine());
        assertEquals(2, info.ranges().getFirst().newEndLine());
    }

    @Test
    void replaceSpanningLinesReportsOldSpanAndNewSpan() {
        FileEditorResult.ContentInfo info = edit(replace("b\nc", "X\nY\nZ"), "a\nb\nc\nd\n");

        // 旧侧覆盖 b、c 两行；新侧写满三行，二者不必相等。
        assertEquals(2, info.ranges().getFirst().oldStartLine());
        assertEquals(3, info.ranges().getFirst().oldEndLine());
        assertEquals(2, info.ranges().getFirst().newStartLine());
        assertEquals(4, info.ranges().getFirst().newEndLine());
    }

    @Test
    void trailingNewlineInNewTextDoesNotAddAnExtraLine() {
        FileEditorResult.ContentInfo info = edit(replace("b\nc", "X\n"), "a\nb\nc\nd\n");

        assertEquals(2, info.ranges().getFirst().newStartLine());
        assertEquals(2, info.ranges().getFirst().newEndLine());
    }

    @Test
    void deleteKeepsOnlyOldSide() {
        FileEditorResult.ContentInfo info = edit(delete("b\n"), "a\nb\nc\n");

        assertEquals(2, info.ranges().getFirst().oldStartLine());
        assertEquals(2, info.ranges().getFirst().oldEndLine());
        assertEquals(0, info.ranges().getFirst().newStartLine());
        assertEquals(0, info.ranges().getFirst().newEndLine());
    }

    @Test
    void insertAfterAnchorStartsOnAnchorLine() {
        FileEditorResult.ContentInfo info = edit(insert("INSERT_AFTER", "a", "X\n"), "a\nb\n");

        assertEquals(0, info.ranges().getFirst().oldStartLine());
        assertEquals(0, info.ranges().getFirst().oldEndLine());
        assertEquals(1, info.ranges().getFirst().newStartLine());
        assertEquals(1, info.ranges().getFirst().newEndLine());
    }

    @Test
    void insertBeforeAnchorStartsOnAnchorLine() {
        FileEditorResult.ContentInfo info = edit(insert("INSERT_BEFORE", "b", "X\nY\n"), "a\nb\n");

        assertEquals(2, info.ranges().getFirst().newStartLine());
        assertEquals(3, info.ranges().getFirst().newEndLine());
    }

    @Test
    void newFileStartsAtFirstLine() {
        FileEditorResult.ContentInfo info = edit(insert("INSERT_AFTER", null, "l1\nl2\n"), "");

        assertEquals(0, info.ranges().getFirst().oldStartLine());
        assertEquals(0, info.ranges().getFirst().oldEndLine());
        assertEquals(1, info.ranges().getFirst().newStartLine());
        assertEquals(2, info.ranges().getFirst().newEndLine());
    }

    @Test
    void insertionAtEndOfFileStartsOnTheNextLine() {
        // anchorEnd 等于内容长度：新内容落在文件末尾之后的第 3 行，不是第 2 行的行内。
        FileEditorResult.ContentInfo info = edit(insert("INSERT_AFTER", "b\n", "X\n"), "a\nb\n");

        assertEquals(3, info.ranges().getFirst().newStartLine());
        assertEquals(3, info.ranges().getFirst().newEndLine());
    }

    @Test
    void emptyInsertionCollapsesToTheInsertionLine() {
        // 插入空字符串是无操作编辑：新侧区间退化成插入点那一行，不能算出 0 或负数行号。
        FileEditorResult.ContentInfo info = edit(insert("INSERT_AFTER", "a", ""), "a\nb\n");

        assertEquals(1, info.ranges().getFirst().newStartLine());
        assertEquals(1, info.ranges().getFirst().newEndLine());
        assertEquals("a\nb\n", info.newContent());
    }

    @Test
    void editResultStillCarriesFullContentsForWriting() {
        FileEditorResult.ContentInfo info = edit(replace("beta", "BETA"), "alpha\nbeta\n");

        assertTrue(info.newContent().contains("BETA"));
        assertEquals("alpha\nbeta\n", info.oldContent());
    }

    @Test
    void multiEditsApplyAtomicallyOutOfOrderAndComputeLineRangesInRequestOrder() {
        String content = "line1\nline2\nline3\nline4\nline5\n";
        List<EditOperation> edits = List.of(
                // 故意乱序：先改第 4 行，再在第 1 行前插两行，再删第 2 行，最后在第 5 行后追加
                new EditOperation("REPLACE", null, "line4", "FOUR-A\nFOUR-B"),
                new EditOperation("INSERT_BEFORE", "line1", null, "head1\nhead2\n"),
                new EditOperation("DELETE", null, "line2\n", null),
                new EditOperation("INSERT_AFTER", "line5\n", null, "tail\n")
        );

        FileEditorResult result = FileEditor.edit(edits, content);
        assertTrue(result.isSuccess(), result.getErrMsg());
        FileEditorResult.ContentInfo info = result.getData();

        assertEquals("head1\nhead2\nline1\nline3\nFOUR-A\nFOUR-B\nline5\ntail\n", info.newContent());
        List<EditLineRange> ranges = info.ranges();
        assertEquals(4, ranges.size());

        // edits[0]: REPLACE line4 -> FOUR-A / FOUR-B（前面插2行、删1行，新行从第5行起）
        assertEquals(new EditLineRange(4, 4, 5, 6), ranges.get(0));
        // edits[1]: INSERT_BEFORE line1 -> head1 / head2
        assertEquals(new EditLineRange(0, 0, 1, 2), ranges.get(1));
        // edits[2]: DELETE line2\n
        assertEquals(new EditLineRange(2, 2, 0, 0), ranges.get(2));
        // edits[3]: INSERT_AFTER line5\n -> tail\n
        assertEquals(new EditLineRange(0, 0, 8, 8), ranges.get(3));

        // 顶层行号字段对应第一处编辑
        assertEquals(ranges.getFirst().oldStartLine(), info.ranges().getFirst().oldStartLine());
        assertEquals(ranges.getFirst().newEndLine(), info.ranges().getFirst().newEndLine());
    }

    @Test
    void multiEditsAggregateFailuresAndRejectOverlapsOrDuplicateInsertions() {
        String content = "alpha\nbeta\ngamma\nbeta\n";

        // 多个匹配失败一次性全部报告
        FileEditorResult multiErrors = FileEditor.edit(List.of(
                new EditOperation("REPLACE", null, "missing", "x"),
                new EditOperation("REPLACE", null, "beta", "BETA")
        ), content);
        assertFalse(multiErrors.isSuccess());
        assertTrue(multiErrors.getErrMsg().contains("edits[0]"), multiErrors.getErrMsg());
        assertTrue(multiErrors.getErrMsg().contains("edits[1]"), multiErrors.getErrMsg());
        assertTrue(multiErrors.getErrMsg().contains("matched multiple locations"), multiErrors.getErrMsg());

        // 区间重叠
        FileEditorResult overlap = FileEditor.edit(List.of(
                new EditOperation("REPLACE", null, "alpha\nbeta", "X"),
                new EditOperation("DELETE", null, "beta\ngamma", null)
        ), content);
        assertFalse(overlap.isSuccess());
        assertTrue(overlap.getErrMsg().contains("overlapping"), overlap.getErrMsg());

        // 插入落在替换区间内部
        FileEditorResult insertInsideReplace = FileEditor.edit(List.of(
                new EditOperation("REPLACE", null, "alpha\ngamma", "X"),
                new EditOperation("INSERT_BEFORE", "gamma", null, "Y")
        ), "alpha\ngamma\n");
        assertFalse(insertInsideReplace.isSuccess());
        assertTrue(insertInsideReplace.getErrMsg().contains("overlapping"), insertInsideReplace.getErrMsg());

        // 同一点两处插入
        FileEditorResult samePoint = FileEditor.edit(List.of(
                new EditOperation("INSERT_AFTER", "alpha", null, "A"),
                new EditOperation("INSERT_BEFORE", "\ngamma", null, "B")
        ), "alpha\ngamma\n");
        assertFalse(samePoint.isSuccess());
        assertTrue(samePoint.getErrMsg().contains("insert at the same position"), samePoint.getErrMsg());

        // 相邻非重叠区允许
        FileEditorResult adjacent = FileEditor.edit(List.of(
                new EditOperation("DELETE", null, "alpha\n", null),
                new EditOperation("REPLACE", null, "gamma\n", "GAMMA\n")
        ), "alpha\ngamma\n");
        assertTrue(adjacent.isSuccess(), adjacent.getErrMsg());
        assertEquals("GAMMA\n", adjacent.getData().newContent());

        // 空文件只允许一处插入，且非法 type 返回错误而不是抛异常
        assertFalse(FileEditor.edit(List.of(
                new EditOperation("INSERT_AFTER", null, null, "a"),
                new EditOperation("INSERT_AFTER", null, null, "b")
        ), "").isSuccess());
        assertFalse(FileEditor.edit(List.of(
                new EditOperation("INVALID", null, null, "a")
        ), "").isSuccess());
    }

    private FileEditorResult.ContentInfo edit(EditOperation op, String content) {
        FileEditorResult result = FileEditor.edit(List.of(op), content);
        assertTrue(result.isSuccess(), result.getErrMsg());
        return result.getData();
    }

    private EditOperation replace(String oldText, String newText) {
        return new EditOperation("REPLACE", null, oldText, newText);
    }

    private EditOperation delete(String oldText) {
        return new EditOperation("DELETE", null, oldText, null);
    }

    private EditOperation insert(String type, String anchor, String newText) {
        return new EditOperation(type, anchor, null, newText);
    }
}
