package com.summit.dp.workflow.infrastructure.review;

import com.summit.core.agent.Execution;
import com.summit.core.conversation.api.ToolCallRequest;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.core.conversation.message.Message;
import com.summit.dp.shared.vo.block.ToolSurface;
import com.summit.dp.workflow.infrastructure.tools.file.record.DiffResult;
import com.summit.dp.workflow.infrastructure.tools.file.record.Differ;
import com.summit.dp.workflow.infrastructure.tools.file.record.FileRecord;
import com.summit.dp.workflow.infrastructure.tools.file.record.FileRecordManager;
import com.summit.dp.workflow.infrastructure.tools.file.record.UnifiedDiffReplayer;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 审查上下文提炼器：从执行上下文拆分最终交付正文与 {@code [过程回放]}，并结合 {@link FileRecordManager}
 * 汇总本轮文件净改动为 {@code [工作产物]}。
 *
 * <p><b>正文拆分口径</b>：遍历本轮所有 AI 正文，取最后一次独占调用 {@code execution_finish} 批次的正文作为
 * {@code actual_output}；其余非空 AI 正文按序进入 {@code [过程回放]}，帮裁判补齐中间分析与结论。</p>
 *
 * <p><b>工作产物口径</b>：直接复用 {@link FileRecordManager} 的文件改动记录，按分段重放基线计算每个文件的
 * 净增删行数（{@code +plusLines -minusLines}），与前端改动清单保持同一数据源。</p>
 */
@Component
@RequiredArgsConstructor
public class ReviewEvidenceCollector {

    /** 过程回放区段上限：保尾裁头，确保最终过程说明与紧随其后的 [工作产物] 不被总上限挤掉。 */
    private static final int MAX_REPLAY_CHARS = 4000;

    private final FileRecordManager fileRecords;
    private final Differ differ;

    /**
     * 提炼一次执行的最终正文、过程回放与工作产物。
     *
     * @param execution 本次执行快照
     * @return 拆分后的最终正文与格式化后的 {@code [过程回放]} / {@code [工作产物]} 文本
     */
    public ReviewEvidence collect(Execution execution) {
        if (execution == null) {
            return new ReviewEvidence(null, formatEvidence(List.of(), List.of()));
        }
        AiTextSplit split = splitAiTexts(execution);
        List<String> artifacts = collectWorkArtifacts(execution.getId());
        return new ReviewEvidence(split.actualOutput(), formatEvidence(split.processReplay(), artifacts));
    }

    /**
     * 过滤执行上下文中的所有 AI 正文：
     * <ul>
     *   <li>优先取最后一个独占调用 {@code execution_finish} 批次作为 {@code actualOutput}；</li>
     *   <li>若无此类批次（例如纯文本收尾），回退到最后一个无真实工具调用的 AI 批次；</li>
     *   <li>其余非空 AI 正文按时间顺序进入 {@code processReplay}。</li>
     * </ul>
     */
    private static AiTextSplit splitAiTexts(Execution execution) {
        List<Message> messages = execution.getMessages();
        List<AiMessageEntity> aiMessages = new ArrayList<>();
        if (messages != null) {
            for (Message message : messages) {
                if (message instanceof AiMessageEntity ai) {
                    aiMessages.add(ai);
                }
            }
        }
        if (aiMessages.isEmpty()) {
            AiMessageEntity fallback = execution.getAiMessage();
            if (fallback != null && ToolSurface.renderable(fallback.getToolCalls()).isEmpty()) {
                return new AiTextSplit(blankToNull(fallback.text()), List.of());
            }
            return new AiTextSplit(null, List.of());
        }

        int finalIndex = findFinalOutputIndex(aiMessages);
        String actualOutput = finalIndex >= 0 ? blankToNull(aiMessages.get(finalIndex).text()) : null;
        List<String> replay = new ArrayList<>();
        for (int i = 0; i < aiMessages.size(); i++) {
            if (i == finalIndex) {
                continue;
            }
            String text = blankToNull(aiMessages.get(i).text());
            if (text != null) {
                replay.add(text);
            }
        }
        return new AiTextSplit(actualOutput, replay);
    }

    private static int findFinalOutputIndex(List<AiMessageEntity> aiMessages) {
        for (int i = aiMessages.size() - 1; i >= 0; i--) {
            if (isExclusiveExecutionFinish(aiMessages.get(i))) {
                return i;
            }
        }
        for (int i = aiMessages.size() - 1; i >= 0; i--) {
            if (ToolSurface.renderable(aiMessages.get(i).getToolCalls()).isEmpty()) {
                return i;
            }
        }
        return -1;
    }

    /** 独占调用了 {@code execution_finish}：工具列表非空、至少含一次 {@code execution_finish} 且不含其他工具。 */
    private static boolean isExclusiveExecutionFinish(AiMessageEntity ai) {
        List<ToolCallRequest> toolCalls = ai.getToolCalls();
        if (toolCalls == null || toolCalls.isEmpty()) {
            return false;
        }
        boolean hasFinish = false;
        for (ToolCallRequest call : toolCalls) {
            if (call == null) {
                continue;
            }
            if (ToolSurface.EXECUTION_FINISH.equals(call.name())) {
                hasFinish = true;
            } else {
                return false;
            }
        }
        return hasFinish;
    }

    /** 从 {@link FileRecordManager} 读取本轮文件改动记录，按文件汇总净增删行数。 */
    private List<String> collectWorkArtifacts(String executionId) {
        if (executionId == null || executionId.isBlank()) {
            return List.of();
        }
        List<FileRecord> records = fileRecords.listRecords(executionId);
        if (records == null || records.isEmpty()) {
            return List.of();
        }
        Map<String, List<FileRecord>> byFile = new LinkedHashMap<>();
        for (FileRecord record : records) {
            if (record == null || record.filePath() == null || record.filePath().isBlank()) {
                continue;
            }
            byFile.computeIfAbsent(record.filePath(), path -> new ArrayList<>()).add(record);
        }
        List<String> items = new ArrayList<>(byFile.size());
        byFile.forEach((path, fileRecordList) -> items.add(formatFileItem(path, fileRecordList)));
        return items;
    }

    private String formatFileItem(String path, List<FileRecord> fileRecordList) {
        List<FileRecord> segment = latestSegment(fileRecordList);
        FileRecord head = segment.getFirst();
        int plusLines = 0;
        int minusLines = 0;
        DiffResult combined = replayDiff(path, head, segment);
        if (combined != null) {
            plusLines = combined.plusLines();
            minusLines = combined.minusLines();
        } else {
            for (FileRecord record : segment) {
                plusLines += record.plusLines();
                minusLines += record.minusLines();
            }
        }
        return "- " + path + " +" + plusLines + " -" + minusLines;
    }

    private DiffResult replayDiff(String path, FileRecord head, List<FileRecord> segment) {
        if (head.baseline() == null && head.baselineMissing()) {
            return null;
        }
        List<String> diffs = segment.stream().map(FileRecord::diff).toList();
        if (diffs.stream().anyMatch(diff -> diff == null)) {
            return null;
        }
        Optional<String> replayed = UnifiedDiffReplayer.replay(head.baseline(), diffs);
        if (replayed.isEmpty()) {
            return null;
        }
        return differ.diff(path, head.baseline() == null ? "" : head.baseline(), replayed.get());
    }

    private static List<FileRecord> latestSegment(List<FileRecord> records) {
        int start = 0;
        for (int i = 0; i < records.size(); i++) {
            FileRecord record = records.get(i);
            if (record.segmentStart() || record.baseline() != null) {
                start = i;
            }
        }
        return records.subList(start, records.size());
    }

    private static String formatEvidence(List<String> replayTexts, List<String> artifacts) {
        StringBuilder summary = new StringBuilder();
        summary.append("[过程回放]\n");
        if (replayTexts.isEmpty()) {
            summary.append("- 无\n");
        } else {
            summary.append(capTail(joinNumbered(replayTexts), MAX_REPLAY_CHARS)).append('\n');
        }
        summary.append("\n[工作产物]\n");
        if (artifacts.isEmpty()) {
            summary.append("- 无\n");
        } else {
            artifacts.forEach(item -> summary.append(item).append('\n'));
        }
        return summary.toString();
    }

    private static String joinNumbered(List<String> items) {
        StringBuilder joined = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) {
                joined.append('\n');
            }
            joined.append(i + 1).append(". ").append(items.get(i));
        }
        return joined.toString();
    }

    /** 过程回放超长时保尾裁头：后面的分析与修复说明更贴近最终状态。 */
    private static String capTail(String text, int limit) {
        if (text.length() <= limit) {
            return text;
        }
        return "…" + text.substring(text.length() - limit);
    }

    private static String blankToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.strip();
    }

    private record AiTextSplit(String actualOutput, List<String> processReplay) {
    }
}
