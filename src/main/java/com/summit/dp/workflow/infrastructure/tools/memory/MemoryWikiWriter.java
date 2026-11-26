package com.summit.dp.workflow.infrastructure.tools.memory;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.anno.Tool;
import com.summit.core.anno.type.ObjectValue;
import com.summit.core.anno.type.StringValue;
import com.summit.core.anno.type.ToolProperty;
import com.summit.core.anno.type.Value;
import com.summit.core.anno.type.ValueType;
import com.summit.core.tool.ConcurrentPolicy;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.core.tool.ToolExecutor;
import com.summit.dp.execution.ExecutionAttributes;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.tools.application.port.ToolCatalog;
import com.summit.dp.workflow.infrastructure.memory.MemoryCompactionService;
import com.summit.dp.workflow.infrastructure.tools.arguments.ToolArgumentReader;
import com.summit.dp.workflow.infrastructure.tools.arguments.WriteWikiArgument;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * 写入项目模块记忆 wiki 的专用工具：收口写后索引刷新与容量/重名提醒。
 *
 * <p>超限与重名提醒直接附在本次工具回执里，既能当场反馈给模型整理或拆分，
 * 又不会改写既有对话历史去打穿提示词前缀缓存。</p>
 */
@Component
@RequiredArgsConstructor
@Tool(
        id = ToolCatalog.WRITE_WIKI,
        name = ToolCatalog.WRITE_WIKI,
        description = "创建、覆盖或追加当前项目的记忆 wiki（自动刷新项目 wiki 索引）。"
                + "返回写入摘要与 warnings 提醒（单篇超限、目录超 30 篇、疑似重名等）。",
        executor = MemoryWikiWriter.class,
        parameters = @ObjectValue(
                properties = {
                        @ToolProperty(key = "wikiName", value = @Value(type = ValueType.STRING,
                                description = "wiki 名称，相对 wiki 根目录、含 .md 扩展名，如 记忆系统.md 或 子目录/模块.md；"
                                        + "不要带 .lingxi/memory/wiki 前缀。")),
                        @ToolProperty(key = "content", value = @Value(type = ValueType.STRING,
                                description = "写入的 Markdown 正文或追加片段；APPEND 模式下不会自动补换行。")),
                        @ToolProperty(key = "mode", value = @Value(type = ValueType.STRING,
                                description = "写入模式：CREATE 仅新建（存在则报错），OVERRIDE 新建或覆盖全文（默认），APPEND 末尾追加。",
                                stringValue = @StringValue(enums = {"CREATE", "OVERRIDE", "APPEND"})))
                },
                required = {"wikiName", "content"}),
        concurrentPolicy = ConcurrentPolicy.SERIAL_MUTATION,
        maxOutput = 2_000,
        // 含落盘后最多 1 次旁路精简（压缩模型单次超时 60s），30s 会在慢模型下把「已写成功」判成超时。
        timeout = 120L)
public class MemoryWikiWriter implements ToolExecutor {

    private final ObjectMapper objectMapper;
    private final ObjectProvider<MemoryWikiManager> managers;
    private final MemoryCompactionService compactionService;

    @Override
    public @NonNull ToolExecuteResult execute(ToolExecution toolExecution) {
        try {
            return write(toolExecution);
        } catch (Exception error) {
            return ToolExecuteResult.err("写入记忆 wiki 失败: " + error.getMessage());
        }
    }

    private ToolExecuteResult write(ToolExecution toolExecution) throws IOException {
        throwIf(ExecutionAttributes.readLong(toolExecution.getAttributes(), ExecutionAttributes.WORKSPACE_ID) == null,
                "当前会话未指定项目，无法写入项目记忆 wiki；仍可继续交流，无需先选择工作空间");

        WriteWikiArgument argument = ToolArgumentReader.read(toolExecution.getArgs(), WriteWikiArgument.class);
        throwIf(argument.getWikiName() == null || argument.getWikiName().isBlank(), "记忆 wiki 名称不能为空");
        throwIf(argument.getContent() == null, "写入记忆 wiki 时必须提供 content");
        MemoryWikiManager.WriteMode mode = MemoryWikiManager.WriteMode.parse(argument.getMode());

        MemoryWikiManager manager = managers.getObject();
        MemoryWikiManager.WriteOutcome outcome = manager.writeWiki(
                toolExecution.getWorkspace(), argument.getWikiName(), mode, argument.getContent());

        MemoryCompactionService.CompactionOutcome compaction = compactionService.compactWikiIfOverLimit(
                toolExecution.getWorkspace(), manager, outcome.wikiName());
        String finalContent = compaction.compacted()
                ? manager.findWikiDetail(outcome.wikiName())
                : outcome.finalContent();
        int estimatedTokens = compactionService.estimateTokens(finalContent);
        int maxTokens = manager.getMaxTokens();
        int lines = finalContent == null || finalContent.isEmpty() ? 0 : (int) finalContent.lines().count();
        List<String> warnings = buildWarnings(outcome, estimatedTokens, maxTokens);

        WriteResult payload = new WriteResult(
                outcome.wikiName(),
                mode.name(),
                outcome.created(),
                lines,
                estimatedTokens,
                maxTokens,
                outcome.totalWikis(),
                warnings);
        return ToolExecuteResult.success(objectMapper.writeValueAsString(payload));
    }

    private List<String> buildWarnings(MemoryWikiManager.WriteOutcome outcome, int estimatedTokens, int maxTokens) {
        List<String> warnings = new ArrayList<>();
        if (maxTokens > 0 && estimatedTokens > maxTokens) {
            warnings.add("【单篇 wiki 超限提醒】当前估算 " + estimatedTokens + " token，已超过 " + maxTokens
                    + " token 软上限；请精简过程细节或按子域拆分成多篇 wiki。");
        }
        if (outcome.created() && outcome.totalWikis() > MemoryWikiLimits.MAX_ENTRIES) {
            warnings.add("【wiki 目录超限提醒】当前项目共有 " + outcome.totalWikis() + " 篇 wiki，超过默认目录上限 "
                    + MemoryWikiLimits.MAX_ENTRIES + " 篇；新增篇目不会出现在默认目录中，建议合并同域模块 wiki。");
        }
        if (outcome.created() && !outcome.similarNames().isEmpty()) {
            warnings.add("【疑似重名 wiki 提醒】目录中已存在相近篇目："
                    + String.join("、", outcome.similarNames()) + "；若属同一模块请考虑合并，避免知识分裂。");
        }
        return List.copyOf(warnings);
    }

    private void throwIf(boolean condition, String err) {
        if (condition) throw new ClientException(err);
    }

    public record WriteResult(String wikiName, String mode, boolean created, int lines,
                              int estimatedTokens, int maxTokens, int totalWikis, List<String> warnings) {
    }
}
