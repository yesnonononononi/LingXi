package com.summit.lx.workflow.infrastructure.tools.file;

import com.summit.core.tool.ToolExecution;
import com.summit.lx.execution.ExecutionEventMetadata;
import com.summit.lx.workflow.infrastructure.tools.file.record.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.Serializable;

/**
 * 已落盘改动的登记与广播，改动文件的工具共用（编辑、写入、删除、记忆 wiki、用户长期记忆、生图产物）。
 *
 * <p>顺序固定：先落盘、再登记。反过来会把没写进文件的内容当成可回滚记录。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class FileEditRecorder {

    private final Differ differ;
    private final FileRecordManager fileRecordManager;

    public FileEditReport record(ToolExecution toolExecution, FileMutation mutation) {
        DiffResult diff = differ.diff(mutation.diffName(),
                mutation.oldContent() == null ? "" : mutation.oldContent(), mutation.newContent());
        return new FileEditReport(mutation, diff, register(toolExecution, mutation, diff));
    }

    private Serializable register(ToolExecution toolExecution, FileMutation mutation, DiffResult diff) {
        try {
            return fileRecordManager.record(toolExecution.getExecutionId(), businessTurnId(toolExecution),
                    FileRecord.builder()
                            .filePath(mutation.filePath())
                            // 基线只对分段起点有效，是否保留由登记器判定；这里如实给出「改之前是什么」。
                            .baseline(mutation.oldContent())
                            // 生成失败存 null，与「改动后内容没变」（成功但无 hunk）区分开：
                            // 两者都是空串会让读侧把「没有改动」误报成「登记失败」。
                            .diff(diff == null || !diff.isSuccess() ? null : diff.unifiedDiff())
                            .plusLines(diff == null ? 0 : diff.plusLines())
                            .minusLines(diff == null ? 0 : diff.minusLines())
                            // 改完之后的摘要：登记下一条时靠它发现链被工具外的修改打断。
                            // 无文本内容的产物（生图）拿不到正文，按落盘字节给出的摘要登记。
                            .contentDigest(digestOf(mutation))
                            .build());
        } catch (Exception e) {
            // 文件已经落盘；登记失败仍返回写入结果，只是这一改动事后查不到差异。
            log.warn("登记已落盘编辑失败: filePath={}, executionId={}, reason={}",
                    mutation.filePath(), toolExecution.getExecutionId(), e.getMessage());
            return null;
        }
    }

    /** 改后摘要：文本改动按改后正文现算，无文本内容的产物（生图）由调用方给出字节摘要。 */
    private static String digestOf(FileMutation mutation) {
        String explicit = mutation.contentDigest();
        return explicit != null ? explicit : ContentDigest.compute(mutation.newContent());
    }

    /**
     * 取本轮的业务轮次 ID（{@code chat_turn} 主键）。
     *
     * <p><b>不能用 {@code toolExecution.getTurnId()}</b>：框架 {@code DefaultToolExecutionManager}
     * 把它赋成了 {@code command.executionId()}，那是执行标识而不是轮次主键。用它当轮次，
     * 轮次汇总与整轮撤销一条也匹配不到 —— 清单恒空、撤销恒 0，且不会报错。</p>
     */
    private String businessTurnId(ToolExecution toolExecution) {
        Object turnId = toolExecution.getEventMetaData().get(ExecutionEventMetadata.TURN_ID);
        return turnId == null ? null : turnId.toString();
    }
}