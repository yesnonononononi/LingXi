package com.summit.dp.workflow.infrastructure.memory;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.anno.Tool;
import com.summit.core.anno.type.*;
import com.summit.core.tool.ConcurrentPolicy;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.core.tool.ToolExecutor;
import com.summit.core.tool.ToolResultType;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.tools.application.port.ToolCatalog;
import com.summit.dp.workflow.infrastructure.tools.arguments.ToolArgumentReader;
import com.summit.dp.workflow.infrastructure.tools.arguments.WriteUserMemoryArgument;
import com.summit.dp.workflow.infrastructure.tools.file.FileEditRecorder;
import com.summit.dp.workflow.infrastructure.tools.file.FileEditReport;
import com.summit.dp.workflow.infrastructure.tools.file.FileMutation;
import com.summit.dp.workflow.infrastructure.tools.file.edit.EditLineRange;
import com.summit.dp.workflow.infrastructure.tools.file.edit.FileEditorResult;
import com.summit.dp.workflow.infrastructure.tools.file.record.ContentLines;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 写入跨项目用户级长期记忆的专用工具：直接落盘 {@code user/memory.md}，不触发工作区越界审批。
 *
 * <p>落盘后按文件工具的差异链路登记一条改动记录：记的是「写入前全文 → 本次调用结束后的全文」，
 * 自动精简的改写也算在内（它确实是这次调用造成的）。路径在用户目录下，记录里给绝对路径，
 * 差异与增删行数因此和普通文件改动同口径。</p>
 */
@Component
@RequiredArgsConstructor
@Tool(
        id = ToolCatalog.WRITE_USER_MEMORY,
        name = ToolCatalog.WRITE_USER_MEMORY,
        description = "写入或精简跨项目用户长期记忆（~/.lingxi/memory/user/memory.md），用于记录用户跨项目偏好、稳定约定或纠偏。"
                + "不依赖当前是否绑定项目；超出 token 上限时会自动尝试单次压缩。",
        executor = UserMemoryWriter.class,
        parameters = @ObjectValue(
                properties = {
                        @ToolProperty(key = "content", value = @Value(type = ValueType.STRING,
                                description = "写入的 Markdown 条目或正文；APPEND 模式（默认）追加新偏好，OVERRIDE 模式替换全文用于去重精简。")),
                        @ToolProperty(key = "mode", value = @Value(type = ValueType.STRING,
                                description = "写入模式：APPEND 追加（默认），OVERRIDE 覆盖全文。",
                                stringValue = @StringValue(enums = {"APPEND", "OVERRIDE"})))
                },
                required = {"content"}),
        concurrentPolicy = ConcurrentPolicy.SERIAL,
        hasSideEffects = true,
        maxOutput = 2_000,
        // 含落盘后最多 1 次旁路精简（压缩模型单次超时 60s），30s 会在慢模型下把「已写成功」判成超时。
        timeout = 120_000L)
public class UserMemoryWriter implements ToolExecutor {

    private final ObjectMapper objectMapper;
    private final UserMemoryStore store;
    private final MemoryCompactionService compactionService;
    private final FileEditRecorder fileEditRecorder;

    @Override
    public @NonNull ToolExecuteResult execute(ToolExecution toolExecution) {
        try {
            return write(toolExecution);
        } catch (Exception error) {
            return ToolExecuteResult.err("写入用户长期记忆失败: " + error.getMessage());
        }
    }

    private ToolExecuteResult write(ToolExecution toolExecution) throws IOException {
        WriteUserMemoryArgument argument =
                ToolArgumentReader.read(toolExecution.getArgs(), WriteUserMemoryArgument.class);
        throwIf(argument.getContent() == null, "写入用户长期记忆时必须提供 content");
        String mode = parseMode(argument.getMode());
        boolean append = "APPEND".equals(mode);

        FileEditorResult.ContentInfo written = store.write(argument.getContent(), append);
        MemoryCompactionService.CompactionOutcome compaction = compactionService.compactUserMemoryIfOverLimit(store);
        // 自动精简会把文件整份改写：落盘后的最终全文以它为准，登记的是这次调用真正改出来的内容。
        String latest = compaction.compacted() ? store.read() : written.newContent();
        int maxTokens = store.maxTokens();
        int lines = latest.isEmpty() ? 0 : (int) latest.lines().count();

        List<String> warnings = new ArrayList<>();
        if (maxTokens > 0 && compaction.finalTokens() > maxTokens) {
            warnings.add("【用户长期记忆超限提醒】当前估算 " + compaction.finalTokens() + " token，已超过 " + maxTokens
                    + " token 高水位上限；请使用 OVERRIDE 一次合并精简至 " + store.compactTargetTokens()
                    + " token 以内（低水位目标）。");
        }
        // 写入成功即说明路径有效；记录与前端定位都认绝对路径。
        String memoryPath = store.resolvePath().toString();
        FileEditReport report = fileEditRecorder.record(toolExecution, new FileMutation(
                memoryPath, memoryPath, written.oldContent(), latest,
                rangesOf(written, latest, compaction.compacted())));
        WriteResult payload = new WriteResult(mode, lines, compaction.finalTokens(), maxTokens,
                compaction.compacted(), report.plusLines(), report.minusLines(), warnings);
        return ToolExecuteResult.success(objectMapper.writeValueAsString(payload),
                ToolResultType.NORMAL, report.metadata());
    }

    /**
     * 行号区间：没触发精简时取写入内核算出的那一处（追加就是追加的那几行）；
     * 触发了精简则整份正文都被改写，区间回到全文两侧。
     */
    private List<EditLineRange> rangesOf(FileEditorResult.ContentInfo written, String latest, boolean compacted) {
        if (!compacted) {
            return written.ranges();
        }
        int oldLines = ContentLines.split(written.oldContent()).size();
        int newLines = ContentLines.split(latest).size();
        return List.of(new EditLineRange(oldLines == 0 ? 0 : 1, oldLines, newLines == 0 ? 0 : 1, newLines));
    }

    private String parseMode(String raw) {
        if (raw == null || raw.isBlank()) {
            return "APPEND";
        }
        String normalized = raw.strip().toUpperCase(Locale.ROOT);
        if (!"APPEND".equals(normalized) && !"OVERRIDE".equals(normalized)) {
            throw new ClientException("不支持的写入模式: " + raw + "，仅支持 APPEND / OVERRIDE");
        }
        return normalized;
    }

    private void throwIf(boolean condition, String err) {
        if (condition) throw new ClientException(err);
    }

    /**
     * 写入回执。
     *
     * @param plusLines  本次新增行数（差异口径，与文件改动清单同源）
     * @param minusLines 本次删除行数
     */
    public record WriteResult(String mode, int lines, int estimatedTokens, int maxTokens,
                              boolean autoCompacted, int plusLines, int minusLines, List<String> warnings) {
    }
}
