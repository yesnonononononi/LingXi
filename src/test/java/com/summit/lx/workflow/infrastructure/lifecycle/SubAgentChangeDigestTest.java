package com.summit.lx.workflow.infrastructure.lifecycle;

import com.summit.lx.workflow.application.filerecord.ExecutionFileChange;
import com.summit.lx.workflow.application.filerecord.TurnFileEditSummaryService;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link SubAgentChangeDigest} 格式与上限回归：不拉起 Spring 容器或 H2。
 */
class SubAgentChangeDigestTest {

    @Test
    void capsListedFilesAndFormatsOverflowLine() {
        TurnFileEditSummaryService summaryService = mock(TurnFileEditSummaryService.class);
        List<ExecutionFileChange> changes = new ArrayList<>();
        changes.add(new ExecutionFileChange("D:\\Code\\LingXi\\src\\File0.java", 2, true, false, false));
        changes.add(new ExecutionFileChange("D:\\Code\\LingXi\\docs\\File1.md", 1, false, true, false));
        changes.add(new ExecutionFileChange("D:\\Code\\LingXi\\src\\File2.java", 1, false, false, true));
        for (int i = 3; i < 33; i++) {
            changes.add(new ExecutionFileChange("D:\\Code\\LingXi\\src\\File" + i + ".java", 1, false, false, false));
        }
        when(summaryService.summarizeExecution("1234")).thenReturn(changes);

        SubAgentChangeDigest digest = new SubAgentChangeDigest(summaryService);
        Optional<String> result = digest.digest("1234");

        assertTrue(result.isPresent());
        String text = result.get();
        assertTrue(text.startsWith("本次委派登记到以下文件改动（来自文件工具记录，命令行写入不在其中）：\n"));
        assertTrue(text.contains("- D:\\Code\\LingXi\\src\\File0.java（改 2 次，新建）"));
        assertTrue(text.contains("- D:\\Code\\LingXi\\docs\\File1.md（改 1 次，已回滚）"));
        assertTrue(text.contains("- D:\\Code\\LingXi\\src\\File2.java（改 1 次，已删除）"));
        assertTrue(text.contains("- D:\\Code\\LingXi\\src\\File29.java（改 1 次）"));
        assertFalse(text.contains("File30.java"));
        assertTrue(text.endsWith("\n- 另有 3 个文件未列出"));
        assertTrue(text.length() <= SubAgentChangeDigest.MAX_CHARS);
    }

    @Test
    void returnsEmptyWhenNothingWasRecorded() {
        TurnFileEditSummaryService summaryService = mock(TurnFileEditSummaryService.class);
        when(summaryService.summarizeExecution("1234")).thenReturn(List.of());

        assertTrue(new SubAgentChangeDigest(summaryService).digest("1234").isEmpty());
    }

    @Test
    void stopsAtCharacterCapAndReportsOmittedFiles() {
        TurnFileEditSummaryService summaryService = mock(TurnFileEditSummaryService.class);
        String longPath = "D:\\Code\\LingXi\\" + "deep\\".repeat(140);
        List<ExecutionFileChange> changes = List.of(
                new ExecutionFileChange(longPath + "File0.java", 1, false, false, false),
                new ExecutionFileChange(longPath + "File1.java", 1, false, false, false),
                new ExecutionFileChange(longPath + "File2.java", 1, false, false, false),
                new ExecutionFileChange(longPath + "File3.java", 1, false, false, false));
        when(summaryService.summarizeExecution("1234")).thenReturn(changes);

        String text = new SubAgentChangeDigest(summaryService).digest("1234").orElseThrow();

        long listed = text.lines().filter(line -> line.startsWith("- D:")).count();
        assertTrue(listed > 0 && listed < changes.size());
        assertTrue(text.length() <= SubAgentChangeDigest.MAX_CHARS);
        assertTrue(text.endsWith("个文件未列出"));
    }
}
