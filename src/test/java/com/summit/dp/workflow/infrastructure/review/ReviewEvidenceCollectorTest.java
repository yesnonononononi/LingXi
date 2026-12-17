package com.summit.dp.workflow.infrastructure.review;

import com.summit.core.agent.Execution;
import com.summit.core.conversation.api.ToolCallRequest;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.dp.shared.vo.block.ToolSurface;
import com.summit.dp.workflow.infrastructure.tools.file.edit.EditDiffer;
import com.summit.dp.workflow.infrastructure.tools.file.record.DiffResult;
import com.summit.dp.workflow.infrastructure.tools.file.record.FileRecord;
import com.summit.dp.workflow.infrastructure.tools.file.record.FileRecordManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 审查上下文提炼器验证：独占 {@code execution_finish} 批次作为最终正文，其余 AI 正文进 [过程回放]，
 * 文件改动经 {@link FileRecordManager} 净重放后进 [工作产物]。
 */
class ReviewEvidenceCollectorTest {

    @Test
    @DisplayName("独占 execution_finish 批次作为 actualOutput，混调其他工具的批次归入过程回放")
    void splitsExclusiveExecutionFinishAndProcessReplay() {
        FileRecordManager records = mock(FileRecordManager.class);
        when(records.listRecords("exec-1")).thenReturn(List.of());
        ReviewEvidenceCollector collector = new ReviewEvidenceCollector(records, new EditDiffer());

        Execution execution = mock(Execution.class);
        when(execution.getId()).thenReturn("exec-1");
        when(execution.getMessages()).thenReturn(List.of(
                UserMessageEntity.from("请修复空指针"),
                AiMessageEntity.builder()
                        .text("先检查实现类")
                        .toolCalls(List.of(ToolCallRequest.builder().id("c1").name("read_file").build()))
                        .build(),
                AiMessageEntity.builder()
                        .text("混调了 edit_file 与 execution_finish，不算独占收尾")
                        .toolCalls(List.of(
                                ToolCallRequest.builder().id("c2").name("edit_file").build(),
                                ToolCallRequest.builder().id("c3").name(ToolSurface.EXECUTION_FINISH).build()))
                        .build(),
                AiMessageEntity.builder()
                        .text("已完成修复并补充空值校验")
                        .toolCalls(List.of(ToolCallRequest.builder().id("c4").name(ToolSurface.EXECUTION_FINISH).build()))
                        .build()
        ));

        ReviewEvidence result = collector.collect(execution);

        assertEquals("已完成修复并补充空值校验", result.actualOutput());
        assertTrue(result.evidenceSummary().contains("[过程回放]\n1. 先检查实现类\n2. 混调了 edit_file 与 execution_finish，不算独占收尾"),
                result.evidenceSummary());
        assertFalse(result.evidenceSummary().contains("已完成修复并补充空值校验"),
                "最终正文不应重复出现在过程回放里: " + result.evidenceSummary());
        assertTrue(result.evidenceSummary().contains("[工作产物]\n- 无"), result.evidenceSummary());
    }

    @Test
    @DisplayName("文件改动经 FileRecordManager 净重放后格式化进入 [工作产物]")
    void formatsNetFileChangesIntoWorkArtifacts() {
        EditDiffer differ = new EditDiffer();
        String path = "src/main/java/Foo.java";
        String base = "line1\nline2\n";
        String mid = "line1\nline2-edited\nline3\n";
        String end = "line1\nline2\nline3\nline4\n";
        DiffResult firstDiff = differ.diff(path, base, mid);
        DiffResult secondDiff = differ.diff(path, mid, end);

        FileRecordManager records = mock(FileRecordManager.class);
        when(records.listRecords("exec-2")).thenReturn(List.of(
                FileRecord.builder()
                        .id("r1").executionId("exec-2").filePath(path)
                        .baseline(base).diff(firstDiff.unifiedDiff())
                        .plusLines(firstDiff.plusLines()).minusLines(firstDiff.minusLines())
                        .segmentStart(true).build(),
                FileRecord.builder()
                        .id("r2").executionId("exec-2").filePath(path)
                        .baseline(null).diff(secondDiff.unifiedDiff())
                        .plusLines(secondDiff.plusLines()).minusLines(secondDiff.minusLines())
                        .segmentStart(false).build()
        ));

        Execution execution = mock(Execution.class);
        when(execution.getId()).thenReturn("exec-2");
        when(execution.getMessages()).thenReturn(List.of(
                AiMessageEntity.builder()
                        .text("改动完成")
                        .toolCalls(List.of(ToolCallRequest.builder().id("c1").name(ToolSurface.EXECUTION_FINISH).build()))
                        .build()
        ));

        ReviewEvidence result = new ReviewEvidenceCollector(records, differ).collect(execution);

        assertEquals("改动完成", result.actualOutput());
        assertTrue(result.evidenceSummary().contains("[工作产物]\n- " + path + " +2 -0"),
                "同一文件多次编辑应输出净增删行数而非累加值: " + result.evidenceSummary());
    }
}
