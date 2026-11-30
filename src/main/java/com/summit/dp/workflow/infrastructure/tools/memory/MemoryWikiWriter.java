package com.summit.dp.workflow.infrastructure.tools.memory;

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
import com.summit.dp.workflow.infrastructure.tools.arguments.ToolArgumentReader;
import com.summit.dp.workflow.infrastructure.tools.arguments.WriteWikiArgument;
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
        description = "创建、覆盖或追加当前项目的记忆 wiki（自动刷新项目 wiki 索引）。"
                + "整篇重写用 OVERRIDE，增量用 APPEND，新建用 CREATE；只改既有正文的一小段请用 edit_wiki，不必重吐全文。"
                + "返回写入摘要、增删行数与 warnings 提醒（单篇超限、目录超 30 篇、疑似重名等）。",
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
        timeout = 30L)
public class MemoryWikiWriter implements ToolExecutor {

    private final ObjectProvider<MemoryWikiManager> managers;
    private final WikiWriteReportAssembler reportAssembler;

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
        throwIf(argument.getContent() == null, "写入记忆 wiki 时必须提供 content；只想改一小段请使用 edit_wiki");

        MemoryWikiManager manager = managers.getObject();
        MemoryWikiManager.WriteOutcome outcome = manager.writeWiki(toolExecution.getWorkspace(),
                argument.getWikiName(), MemoryWikiManager.WriteMode.parse(argument.getMode()), argument.getContent());
        return reportAssembler.assemble(toolExecution, manager, outcome);
    }

    private void throwIf(boolean condition, String err) {
        if (condition) throw new ClientException(err);
    }
}
