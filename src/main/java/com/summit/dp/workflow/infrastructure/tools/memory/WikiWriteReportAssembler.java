package com.summit.dp.workflow.infrastructure.tools.memory;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.compact.TokenEstimator;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.core.tool.ToolResultType;
import com.summit.dp.workflow.infrastructure.tools.file.FileEditRecorder;
import com.summit.dp.workflow.infrastructure.tools.file.FileEditReport;
import com.summit.dp.workflow.infrastructure.tools.file.FileMutation;
import com.summit.dp.workflow.infrastructure.tools.file.edit.FileEditorResult;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * wiki 写入的「后置拼接」：把落盘结果拼成模型可读的回执。
 *
 * <p>与 {@link MemoryWikiManager} 的落盘职责分开：这里只读已经写成的正文，负责容量估算、
 * 超限/目录/重名提醒，并按文件工具的差异链路登记一条改动记录（前端因此能看到增删行并可回滚）。
 * 提醒失败不改变写入结果 —— 文件已经落盘，回执少一句话是可以接受的损失。</p>
 */
@Component
@RequiredArgsConstructor
public class WikiWriteReportAssembler {

    private final ObjectMapper objectMapper;
    private final TokenEstimator tokenEstimator;
    private final FileEditRecorder fileEditRecorder;

    /**
     * @param execution 本次工具调用，登记差异时取执行标识与轮次
     * @param manager   当前 wiki 管理器，提供单篇上限与低水位目标
     * @param outcome   已落盘的写入结果
     * @return 带提醒与差异元数据的成功回执
     */
    public ToolExecuteResult assemble(ToolExecution execution, MemoryWikiManager manager,
                                      MemoryWikiManager.WriteOutcome outcome) throws IOException {
        FileEditorResult.ContentInfo content = outcome.content();
        String finalContent = content.newContent();
        boolean empty = finalContent == null || finalContent.isEmpty();
        int estimatedTokens = empty ? 0 : tokenEstimator.estimateText(finalContent);
        int maxTokens = manager.getMaxTokens();
        int lines = empty ? 0 : (int) finalContent.lines().count();
        List<String> warnings = buildWarnings(outcome, estimatedTokens, manager);

        FileEditReport report = fileEditRecorder.record(execution, new FileMutation(
                outcome.wikiName(),
                outcome.path().toString(),
                content.oldContent(),
                finalContent,
                content.ranges()));

        Receipt receipt = new Receipt(outcome.wikiName(), outcome.mode(), outcome.created(), lines,
                estimatedTokens, maxTokens, outcome.totalWikis(), report.plusLines(), report.minusLines(), warnings);
        return ToolExecuteResult.success(objectMapper.writeValueAsString(receipt),
                ToolResultType.NORMAL, report.metadata());
    }

    /** 容量两项都从管理器现取：用户在设置里改过之后，回执里的上限与低水位必须同步变化。 */
    private List<String> buildWarnings(MemoryWikiManager.WriteOutcome outcome, int estimatedTokens,
                                       MemoryWikiManager manager) {
        int maxTokens = manager.getMaxTokens();
        int maxEntries = manager.getMaxEntries();
        List<String> warnings = new ArrayList<>();
        if (maxTokens > 0 && estimatedTokens > maxTokens) {
            warnings.add("[Wiki Token Limit Warning] Estimated " + estimatedTokens + " tokens after write, exceeding the " + maxTokens
                    + " token high-watermark limit; compact in one pass to under " + manager.getCompactTargetTokens()
                    + " tokens (low-watermark target) or split by subdomain into multiple wikis to avoid repeated threshold triggers.");
        }
        if (outcome.created() && outcome.totalWikis() > maxEntries) {
            warnings.add("[Wiki Catalog Limit Warning] The project now has " + outcome.totalWikis() + " wikis, exceeding the catalog limit of "
                    + maxEntries + "; newly added entries will not appear in the default catalog—consider merging related module wikis.");
        }
        if (outcome.created() && !outcome.similarNames().isEmpty()) {
            warnings.add("[Possible Duplicate Wiki Warning] Similar entries already exist in the catalog: "
                    + String.join(", ", outcome.similarNames()) + "; consider merging if they cover the same module to avoid knowledge fragmentation.");
        }
        return List.copyOf(warnings);
    }

    /**
     * 写入回执。
     *
     * @param estimatedTokens 落盘后全文的估算 token
     * @param plusLines       本次新增行数；差异不可用时为 {@code null}
     * @param minusLines      本次删除行数；差异不可用时为 {@code null}
     */
    public record Receipt(String wikiName, String mode, boolean created, int lines, int estimatedTokens,
                          int maxTokens, int totalWikis, Integer plusLines, Integer minusLines,
                          List<String> warnings) {
    }
}
