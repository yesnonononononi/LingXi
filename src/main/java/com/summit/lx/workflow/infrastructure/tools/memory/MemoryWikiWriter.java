package com.summit.lx.workflow.infrastructure.tools.memory;

import com.summit.core.anno.Tool;
import com.summit.core.anno.type.*;
import com.summit.core.tool.ConcurrentPolicy;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.core.tool.ToolExecutor;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.tools.application.port.ToolCatalog;
import com.summit.lx.workflow.infrastructure.tools.arguments.ToolArgumentReader;
import com.summit.lx.workflow.infrastructure.tools.arguments.WriteWikiArgument;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * 整篇写入项目记忆 wiki 的专用工具：新建、全文覆盖或末尾追加。
 *
 * <p>只改一小段请用 {@code edit_wiki}：两个工具各自只携带自己需要的字段，模型不必推断
 * 「哪种参数组合对哪种模式有效」。职责切成两段——这里做<b>前置校验</b>，
 * 落盘交给 {@link MemoryWikiManager}，<b>后置拼接</b>（容量估算、提醒、差异登记、回执）
 * 交给 {@link WikiWriteReportAssembler}。</p>
 */
@Component
@RequiredArgsConstructor
@Tool(
        id = ToolCatalog.WRITE_WIKI,
        name = ToolCatalog.WRITE_WIKI,
        description = "Create, overwrite, or append to a project memory wiki (automatically refreshes the project wiki index). "
                + "Use OVERRIDE for full rewrite, APPEND for incremental addition, CREATE for new file only; for small targeted edits to existing content, use edit_wiki instead of rewriting the whole file. "
                + "Returns a write summary, line diff counts, and warnings (per-file token limit, catalog entry limit, possible duplicate names, etc.).",
        executor = MemoryWikiWriter.class,
        parameters = @ObjectValue(
                properties = {
                        @ToolProperty(key = "wikiName", value = @Value(type = ValueType.STRING,
                                description = "Wiki name relative to the wiki root with .md extension, e.g. memory-system.md or subdir/module.md; "
                                        + "do not include the .lingxi/memory/wiki prefix.")),
                        @ToolProperty(key = "content", value = @Value(type = ValueType.STRING,
                                description = "Markdown body or appended snippet to write; APPEND mode does not automatically prepend a newline.")),
                        @ToolProperty(key = "mode", value = @Value(type = ValueType.STRING,
                                description = "Write mode: CREATE (new file only, errors if exists), OVERRIDE (create or overwrite full file, default), APPEND (append to end).",
                                stringValue = @StringValue(enums = {"CREATE", "OVERRIDE", "APPEND"})))
                },
                required = {"wikiName", "content"}),
        concurrentPolicy = ConcurrentPolicy.SERIAL,
        hasSideEffects = true,
        maxOutput = 2_000,
        timeout = 30_000L)
public class MemoryWikiWriter implements ToolExecutor {

    private final ObjectProvider<MemoryWikiManager> managers;
    private final WikiWriteReportAssembler reportAssembler;

    @Override
    public @NonNull ToolExecuteResult execute(ToolExecution toolExecution) {
        try {
            return write(toolExecution);
        } catch (Exception error) {
            return ToolExecuteResult.err("Failed to write memory wiki: " + error.getMessage());
        }
    }

    private ToolExecuteResult write(ToolExecution toolExecution) throws IOException {
        throwIf(ExecutionAttributes.readString(toolExecution.getAttributes(), ExecutionAttributes.CWD) == null,
                "No project workspace is bound to this session, so project memory wiki cannot be written; you can continue the conversation without selecting a workspace");

        WriteWikiArgument argument = ToolArgumentReader.read(toolExecution.getArgs(), WriteWikiArgument.class);
        throwIf(argument.getWikiName() == null || argument.getWikiName().isBlank(), "wikiName must not be blank");
        throwIf(argument.getContent() == null, "content is required when writing a memory wiki; use edit_wiki for a small targeted edit");

        MemoryWikiManager manager = managers.getObject();
        MemoryWikiManager.WriteOutcome outcome = manager.writeWiki(toolExecution.getWorkspace(),
                argument.getWikiName(), MemoryWikiManager.WriteMode.parse(argument.getMode()), argument.getContent());
        return reportAssembler.assemble(toolExecution, manager, outcome);
    }

    private void throwIf(boolean condition, String err) {
        if (condition) throw new ClientException(err);
    }
}
