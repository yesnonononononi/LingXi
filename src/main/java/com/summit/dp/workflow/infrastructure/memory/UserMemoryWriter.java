package com.summit.dp.workflow.infrastructure.memory;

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
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.tools.application.port.ToolCatalog;
import com.summit.dp.workflow.infrastructure.tools.arguments.ToolArgumentReader;
import com.summit.dp.workflow.infrastructure.tools.arguments.WriteUserMemoryArgument;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 写入跨项目用户级长期记忆的专用工具：直接落盘 {@code user/memory.md}，不触发工作区越界审批。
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
        concurrentPolicy = ConcurrentPolicy.SERIAL_MUTATION,
        maxOutput = 2_000,
        // 含落盘后最多 1 次旁路精简（压缩模型单次超时 60s），30s 会在慢模型下把「已写成功」判成超时。
        timeout = 120L)
public class UserMemoryWriter implements ToolExecutor {

    private final ObjectMapper objectMapper;
    private final UserMemoryStore store;
    private final MemoryCompactionService compactionService;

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

        String written = store.write(argument.getContent(), append);
        MemoryCompactionService.CompactionOutcome compaction = compactionService.compactUserMemoryIfOverLimit(store);
        String latest = compaction.compacted() ? store.read() : written;
        int maxTokens = store.maxTokens();
        int lines = latest.isEmpty() ? 0 : (int) latest.lines().count();

        List<String> warnings = new ArrayList<>();
        if (maxTokens > 0 && compaction.finalTokens() > maxTokens) {
            warnings.add("【用户长期记忆超限提醒】当前估算 " + compaction.finalTokens() + " token，已超过 " + maxTokens
                    + " token 高水位上限；请使用 OVERRIDE 一次合并精简至 " + store.compactTargetTokens()
                    + " token 以内（低水位目标）。");
        }
        WriteResult payload = new WriteResult(mode, lines, compaction.finalTokens(), maxTokens,
                compaction.compacted(), warnings);
        return ToolExecuteResult.success(objectMapper.writeValueAsString(payload));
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

    public record WriteResult(String mode, int lines, int estimatedTokens, int maxTokens,
                              boolean autoCompacted, List<String> warnings) {
    }
}
