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
import com.summit.dp.workflow.infrastructure.tools.arguments.EditFileRequest;
import com.summit.dp.workflow.infrastructure.tools.arguments.ToolArgumentReader;
import com.summit.dp.workflow.infrastructure.tools.arguments.WriteWikiArgument;
import com.summit.dp.workflow.infrastructure.tools.file.edit.EditType;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * 写入项目模块记忆 wiki 的专用工具：整篇写入与局部修改共用一条落盘链路。
 *
 * <p>职责切成两段：这里只做<b>前置校验</b>（参数结构与局部片段的定位参数），
 * 落盘交给 {@link MemoryWikiManager}，<b>后置拼接</b>（容量估算、提醒、差异登记、回执）
 * 交给 {@link WikiWriteReportAssembler}。局部修改复用 {@code edit_file} 的编辑内核，
 * 但不复用它的执行器与回执，避免两套工具的校验文案互相污染。</p>
 */
@Component
@RequiredArgsConstructor
@Tool(
        id = ToolCatalog.WRITE_WIKI,
        name = ToolCatalog.WRITE_WIKI,
        description = "创建、覆盖、追加或局部修改当前项目的记忆 wiki（自动刷新项目 wiki 索引）。"
                + "整篇写入用 CREATE/OVERRIDE/APPEND；只改既有正文的一小段时用 mode=EDIT，"
                + "按 type/anchor/oldText/newText 定位，语义与 edit_file 一致。"
                + "返回写入摘要、增删行数与 warnings 提醒（单篇超限、目录超 30 篇、疑似重名等）。",
        executor = MemoryWikiWriter.class,
        parameters = @ObjectValue(
                properties = {
                        @ToolProperty(key = "wikiName", value = @Value(type = ValueType.STRING,
                                description = "wiki 名称，相对 wiki 根目录、含 .md 扩展名，如 记忆系统.md 或 子目录/模块.md；"
                                        + "不要带 .lingxi/memory/wiki 前缀。")),
                        @ToolProperty(key = "mode", value = @Value(type = ValueType.STRING,
                                description = "写入模式：CREATE 仅新建（存在则报错），OVERRIDE 新建或覆盖全文（默认），"
                                        + "APPEND 末尾追加，EDIT 在既有正文上局部修改。",
                                stringValue = @StringValue(enums = {"CREATE", "OVERRIDE", "APPEND", "EDIT"}))),
                        @ToolProperty(key = "content", value = @Value(type = ValueType.STRING,
                                description = "整篇正文或追加片段；CREATE/OVERRIDE 必填（可为空串），APPEND 必填且不自动补换行，"
                                        + "EDIT 模式忽略此字段。")),
                        @ToolProperty(key = "type", value = @Value(type = ValueType.STRING,
                                description = "仅 mode=EDIT 时必填的局部修改类型：REPLACE 用 newText 替换 oldText；"
                                        + "INSERT_BEFORE/INSERT_AFTER 在 anchor 前后插入 newText（不自动补换行）；DELETE 删除 oldText。",
                                stringValue = @StringValue(enums = {"REPLACE", "INSERT_BEFORE", "INSERT_AFTER", "DELETE"}))),
                        @ToolProperty(key = "anchor", value = @Value(type = ValueType.STRING,
                                description = "仅 INSERT_BEFORE / INSERT_AFTER 使用：插入位置的锚点片段，必须全文唯一；"
                                        + "与 oldText 一样是文本片段而非整行，需要独占一行时把换行写进 newText。")),
                        @ToolProperty(key = "oldText", value = @Value(type = ValueType.STRING,
                                description = "仅 REPLACE / DELETE 使用：被替换或删除的原文片段，必须全文唯一。")),
                        @ToolProperty(key = "newText", value = @Value(type = ValueType.STRING,
                                description = "仅 REPLACE / INSERT_* 使用：替换或插入的新文本；DELETE 忽略此字段。"))
                },
                required = {"wikiName"}),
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

        MemoryWikiManager.WriteMode mode = MemoryWikiManager.WriteMode.parse(argument.getMode());
        EditFileRequest localEdit = null;
        if (mode.localEdit()) {
            localEdit = localEditOf(argument);
        } else {
            throwIf(argument.getContent() == null, "写入记忆 wiki 时必须提供 content；只想改一小段请使用 mode=EDIT");
        }

        MemoryWikiManager manager = managers.getObject();
        MemoryWikiManager.WriteOutcome outcome = manager.writeWiki(toolExecution.getWorkspace(),
                new MemoryWikiManager.WriteCommand(argument.getWikiName(), mode, argument.getContent(), localEdit));
        return reportAssembler.assemble(toolExecution, manager, outcome);
    }

    /**
     * 局部修改的入口校验：字段与 {@code edit_file} 同名同义，文案却指向 wiki 写入，
     * 否则模型定位失败时容易切去改文件工具。
     *
     * <p>这里只管「类型是否认得」，片段能不能唯一定位交给编辑内核 —— 它同样在落盘之前，
     * 失败不会留下半截文件。</p>
     */
    private EditFileRequest localEditOf(WriteWikiArgument argument) {
        String type = argument.getType();
        throwIf(type == null || type.isBlank(),
                "局部修改必须提供 type：REPLACE / INSERT_BEFORE / INSERT_AFTER / DELETE");
        try {
            EditType.fromString(type);
        } catch (IllegalArgumentException unsupported) {
            throw new ClientException("不支持的局部修改类型: " + type
                    + "，仅支持 REPLACE / INSERT_BEFORE / INSERT_AFTER / DELETE");
        }
        return EditFileRequest.builder()
                .type(type)
                .anchor(argument.getAnchor())
                .oldText(argument.getOldText())
                .newText(argument.getNewText())
                .build();
    }

    private void throwIf(boolean condition, String err) {
        if (condition) throw new ClientException(err);
    }
}
