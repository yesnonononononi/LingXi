package com.summit.lx.workflow.infrastructure.tools.file.edit;

import com.summit.lx.workflow.infrastructure.tools.file.record.ContentLines;
import com.summit.lx.workflow.infrastructure.tools.file.record.DiffResult;
import com.summit.lx.workflow.infrastructure.tools.file.record.UnifiedDiffReplayer;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 差异生成的行切分口径：末尾换行只表示最后一行结束，空文件是 0 行。
 *
 * <p>口径偏一行的后果不在后端，而在前端：unified diff 末尾多出一条空上下文行后，
 * 前端拿磁盘真实行逐行比对必然失配，整个 hunk 的行号退化成空、删除行号整体前移；
 * 空文件多出的一条空行则会让新建文件的头部显示成 {@code +2 -1}。</p>
 */
class EditDifferTest {

    private final EditDiffer differ = new EditDiffer();

    @Test
    void trailingNewlineDoesNotBecomeAnEmptyContextLine() {
        DiffResult result = differ.diff("demo.txt", "a\nb\nc\nd\nold\n", "a\nb\nc\nd\nnew\n");

        assertTrue(result.isSuccess());
        List<String> lines = result.getDiffs();
        assertEquals("+new", lines.getLast(), "差异必须以真实内容行收尾");
        assertFalse(lines.contains(" "), "上下文行只能来自真实内容行");
        assertEquals(1, result.plusLines());
        assertEquals(1, result.minusLines());
    }

    @Test
    void emptyFileCountsZeroLines() {
        DiffResult created = differ.diff("demo.txt", "", "a\nb");
        assertEquals(2, created.plusLines(), "新建文件从 0 行开始写，不该凭空删掉一条空行");
        assertEquals(0, created.minusLines());

        DiffResult cleared = differ.diff("demo.txt", "a\nb", "");
        assertEquals(0, cleared.plusLines());
        assertEquals(2, cleared.minusLines());
    }

    @Test
    void blankLastLineStaysARealLine() {
        // "a\n\n" 是两行，第二行是空行；删掉它必须记成一条删除行。
        DiffResult result = differ.diff("demo.txt", "a\n\n", "a\n");

        assertEquals(0, result.plusLines());
        assertEquals(1, result.minusLines());
    }

    @Test
    void rewrittenContentKeepsTrailingNewlineReplayable() {
        // 差异按真实行生成，重放必须仍能还原带末尾换行的原文。
        String original = "a\nb\n";
        String updated = "a\nB\n";
        DiffResult result = differ.diff("demo.txt", original, updated);

        assertEquals(updated, UnifiedDiffReplayer.replay(original, List.of(result.unifiedDiff())).orElseThrow());
    }

    @Test
    void replaysRecordsWrittenWithTheOldTrailingNewlineConvention() {
        // 修复前登记的差异把文件末换行也算成一行：hunk 末尾多一条哨兵上下文行。
        // 按现行口径应用会在文件末越界，必须退回旧口径重放，否则历史记录的差异全部报「无法重建」。
        String legacyDiff = String.join("\n", "--- a", "+++ b", "@@ -1,3 +1,3 @@", " a", "-b", "+B", " ");

        assertEquals("a\nB\n", UnifiedDiffReplayer.replay("a\nb\n", List.of(legacyDiff)).orElseThrow());
    }

    @Test
    void replaysLegacyCreationFromEmptyFile() {
        // 旧口径的空文件是「一条空行」，hunk 里带着一条 -空行；带上它反而能把新建记录重建对。
        String legacyDiff = String.join("\n", "--- a", "+++ b", "@@ -1,1 +1,2 @@", "-", "+a", "+b");

        assertEquals("a\nb", UnifiedDiffReplayer.replay(null, List.of(legacyDiff)).orElseThrow());
    }

    @Test
    void replayPreservesAddedTrailingBlankLine() {
        String original = "a\n";
        String updated = "a\n\n";
        DiffResult result = differ.diff("demo.txt", original, updated);

        assertEquals(updated, UnifiedDiffReplayer.replay(original, List.of(result.unifiedDiff())).orElseThrow());
    }

    @Test
    void replayPreservesTrailingBlankLineWhenCreatedFromEmpty() {
        DiffResult result = differ.diff("new.txt", "", "a\n\n");
        String replayed = UnifiedDiffReplayer.replay(null, List.of(result.unifiedDiff())).orElseThrow();

        assertEquals(List.of("a", ""), ContentLines.split(replayed));
    }

    @Test
    void replaysLegacyCreationWithTrailingNewline() {
        String legacyDiff = String.join("\n", "--- a", "+++ b", "@@ -1,1 +1,3 @@", "+a", "+b", " ");

        assertEquals("a\nb\n", UnifiedDiffReplayer.replay(null, List.of(legacyDiff)).orElseThrow());
    }
}
