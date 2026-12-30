package com.summit.lx.workflow.infrastructure.memory;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.anno.Tool;
import com.summit.core.anno.type.*;
import com.summit.core.tool.ConcurrentPolicy;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.core.tool.ToolExecutor;
import com.summit.core.tool.ToolResultType;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.tools.application.port.ToolCatalog;
import com.summit.lx.workflow.infrastructure.harness.ExecutionIdentity;
import com.summit.lx.workflow.infrastructure.tools.arguments.ToolArgumentReader;
import com.summit.lx.workflow.infrastructure.tools.arguments.WriteUserMemoryArgument;
import com.summit.lx.workflow.infrastructure.tools.file.FileEditRecorder;
import com.summit.lx.workflow.infrastructure.tools.file.FileEditReport;
import com.summit.lx.workflow.infrastructure.tools.file.FileMutation;
import com.summit.lx.workflow.infrastructure.tools.file.edit.EditLineRange;
import com.summit.lx.workflow.infrastructure.tools.file.edit.FileEditorResult;
import com.summit.lx.workflow.infrastructure.tools.file.record.ContentLines;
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
        description = "Write or compact cross-project user long-term memory (~/.lingxi/memory/user/memory.md). "
                + "It carries the user's long-term profile (role, domain, primary stack, environment and toolchain, long-term goals) "
                + "and habits (coding/workflow conventions, comment and documentation language, tooling preferences, verification expectations, communication style, explicit corrections). "
                + "Works regardless of whether a project is bound; automatically attempts a single compaction when exceeding the token limit.",
        executor = UserMemoryWriter.class,
        parameters = @ObjectValue(
                properties = {
                        @ToolProperty(key = "content", value = @Value(type = ValueType.STRING,
                                description = "Markdown entry or body to write; APPEND mode (default) appends new profile/habit entries, OVERRIDE mode replaces the entire file for deduplication/compaction and must keep the profile facts.")),
                        @ToolProperty(key = "mode", value = @Value(type = ValueType.STRING,
                                description = "Write mode: APPEND to append (default), OVERRIDE to overwrite the entire file.",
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
            return ToolExecuteResult.err("Failed to write user long-term memory: " + error.getMessage());
        }
    }

    private ToolExecuteResult write(ToolExecution toolExecution) throws IOException {
        WriteUserMemoryArgument argument =
                ToolArgumentReader.read(toolExecution.getArgs(), WriteUserMemoryArgument.class);
        throwIf(argument.getContent() == null, "content is required when writing user long-term memory");
        String mode = parseMode(argument.getMode());
        boolean append = "APPEND".equals(mode);

        FileEditorResult.ContentInfo written = store.write(argument.getContent(), append);
        // 超限自动精简走旁路模型：把本次工具执行的会话上下文一并给它，动态请求头才渲染得出来。
        MemoryCompactionService.CompactionOutcome compaction =
                compactionService.compactUserMemoryIfOverLimit(store, ExecutionIdentity.headerContext(toolExecution));
        // 自动精简会把文件整份改写：落盘后的最终全文以它为准，登记的是这次调用真正改出来的内容。
        String latest = compaction.compacted() ? store.read() : written.newContent();
        int maxTokens = store.maxTokens();
        int lines = latest.isEmpty() ? 0 : (int) latest.lines().count();

        List<String> warnings = new ArrayList<>();
        if (maxTokens > 0 && compaction.finalTokens() > maxTokens) {
            warnings.add("[User Long-Term Memory Limit Warning] Estimated " + compaction.finalTokens() + " tokens, exceeding the " + maxTokens
                    + " token high-watermark limit; please merge and compact in one pass using OVERRIDE to under " + store.compactTargetTokens()
                    + " tokens (low-watermark target).");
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
            throw new ClientException("Unsupported write mode: " + raw + "; only APPEND / OVERRIDE are supported");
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
