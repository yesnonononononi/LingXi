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
import com.summit.dp.workflow.infrastructure.tools.arguments.EditWikiArgument;
import com.summit.dp.workflow.infrastructure.tools.arguments.EditFileRequest;
import com.summit.dp.workflow.infrastructure.tools.arguments.ToolArgumentReader;
import com.summit.dp.workflow.infrastructure.tools.file.edit.EditType;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * 局部修改项目记忆 wiki 的专用工具：与 {@code write_wiki} 的分工是「整篇 vs 一段」，
 * 与 {@code edit_file} 的关系是「同一套编辑内核，不同的落盘与提醒」。
 *
 * <p>不复用 {@code edit_file} 的执行器：那条链路里的路径越界审批、回执格式、登记口径都是文件域的，
 * wiki 侧需要的是命名规范、索引刷新与容量提醒。共用的只有 {@link com.summit.dp.workflow.infrastructure.tools.file.edit.FileEditor}
 * 这一层纯计算内核。</p>
 */
@Component
@RequiredArgsConstructor
@Tool(
        id = ToolCatalog.EDIT_WIKI,
        name = ToolCatalog.EDIT_WIKI,
        description = "局部修改当前项目已有的记忆 wiki，不必重吐全文（整篇新建或覆盖请用 write_wiki）。"
                + "REPLACE 用 newText 替换 oldText；INSERT_BEFORE / INSERT_AFTER 在 anchor 前后插入 newText（不自动补换行）；"
                + "DELETE 删除 oldText。片段必须全文唯一，命中多处会连同上下文报错。"
                + "返回写入摘要、增删行数与容量提醒。",
        executor = EditWikiToolExecutor.class,
        parameters = @ObjectValue(
                properties = {
                        @ToolProperty(key = "wikiName", value = @Value(type = ValueType.STRING,
                                description = "已存在的 wiki 名称，相对 wiki 根目录、含 .md 扩展名，如 记忆系统.md；"
                                        + "不要带 .lingxi/memory/wiki 前缀。")),
                        @ToolProperty(key = "type", value = @Value(type = ValueType.STRING,
                                description = "局部修改类型：REPLACE / INSERT_BEFORE / INSERT_AFTER / DELETE。",
                                stringValue = @StringValue(enums = {"REPLACE", "INSERT_BEFORE", "INSERT_AFTER", "DELETE"}))),
                        @ToolProperty(key = "anchor", value = @Value(type = ValueType.STRING,
                                description = "仅 INSERT_BEFORE / INSERT_AFTER 使用：插入位置的锚点片段，必须全文唯一；"
                                        + "锚点是文本片段而非整行，需要独占一行时把换行写进 newText。")),
                        @ToolProperty(key = "oldText", value = @Value(type = ValueType.STRING,
                                description = "仅 REPLACE / DELETE 使用：被替换或删除的原文片段，必须全文唯一。")),
                        @ToolProperty(key = "newText", value = @Value(type = ValueType.STRING,
                                description = "仅 REPLACE / INSERT_* 使用：替换或插入的新文本；DELETE 忽略此字段。"))
                },
                required = {"wikiName", "type"}),
        concurrentPolicy = ConcurrentPolicy.SERIAL_MUTATION,
        maxOutput = 2_000,
        timeout = 30L)
public class EditWikiToolExecutor implements ToolExecutor {

    private final ObjectProvider<MemoryWikiManager> managers;
    private final WikiWriteReportAssembler reportAssembler;

    @Override
    public @NonNull ToolExecuteResult execute(ToolExecution toolExecution) {
        try {
            return edit(toolExecution);
        } catch (Exception error) {
            return ToolExecuteResult.err("局部修改记忆 wiki 失败: " + error.getMessage());
        }
    }

    private ToolExecuteResult edit(ToolExecution toolExecution) throws IOException {
        throwIf(ExecutionAttributes.readLong(toolExecution.getAttributes(), ExecutionAttributes.WORKSPACE_ID) == null,
                "当前会话未指定项目，无法修改项目记忆 wiki；仍可继续交流，无需先选择工作空间");

        EditWikiArgument argument = ToolArgumentReader.read(toolExecution.getArgs(), EditWikiArgument.class);
        throwIf(argument.getWikiName() == null || argument.getWikiName().isBlank(), "记忆 wiki 名称不能为空");
        throwIf(argument.getType() == null || argument.getType().isBlank(),
                "局部修改必须提供 type：REPLACE / INSERT_BEFORE / INSERT_AFTER / DELETE");
        throwIf(!isSupportedType(argument.getType()),
                "不支持的局部修改类型: " + argument.getType() + "，仅支持 REPLACE / INSERT_BEFORE / INSERT_AFTER / DELETE");

        MemoryWikiManager manager = managers.getObject();
        MemoryWikiManager.WriteOutcome outcome = manager.editWiki(toolExecution.getWorkspace(),
                argument.getWikiName(), toEditRequest(argument));
        return reportAssembler.assemble(toolExecution, manager, outcome);
    }

    /** 与 {@code edit_file} 同构的编辑请求：片段能否唯一定位交给内核判定，这里只做类型白名单。 */
    private EditFileRequest toEditRequest(EditWikiArgument argument) {
        return EditFileRequest.builder()
                .type(argument.getType())
                .anchor(argument.getAnchor())
                .oldText(argument.getOldText())
                .newText(argument.getNewText())
                .build();
    }

    private boolean isSupportedType(String type) {
        try {
            EditType.fromString(type);
            return true;
        } catch (IllegalArgumentException unsupported) {
            return false;
        }
    }

    private void throwIf(boolean condition, String err) {
        if (condition) throw new ClientException(err);
    }
}
