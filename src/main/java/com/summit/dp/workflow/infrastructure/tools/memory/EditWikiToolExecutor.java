package com.summit.dp.workflow.infrastructure.tools.memory;

import com.summit.core.anno.Tool;
import com.summit.core.tool.ConcurrentPolicy;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.core.tool.ToolExecutor;
import com.summit.dp.execution.ExecutionAttributes;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.tools.application.port.ToolCatalog;
import com.summit.dp.workflow.infrastructure.tools.arguments.EditWikiArgument;
import com.summit.dp.workflow.infrastructure.tools.arguments.ToolArgumentReader;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * 局部修改项目记忆 wiki 的专用工具：与 {@code write_wiki} 的分工是「整篇 vs 局部」，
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
                + "每处编辑的 op 可省略：给了 newText 即 REPLACE（用 newText 替换 oldText），只给 oldText 即 DELETE（删除 oldText）；插入必须写明 op 为 INSERT_BEFORE 或 INSERT_AFTER（在 anchor 前 / 后插入 newText），方向没有任何字段能表达。"
                + "同一篇的多处改动放进 edits 一次完成：每处都在改前原文上定位，彼此不得重叠，片段必须全文唯一；"
                + "任一处失败则整篇不写入，并一次性报告全部失败项。"
                + "插入不自动补换行，需要独占一行时把换行写进 newText。返回写入摘要、增删行数与容量提醒。",
        executor = EditWikiToolExecutor.class,
        parametersJsonSchema = """
                {
                  "type": "object",
                  "properties": {
                    "wikiName": {
                      "type": "string",
                      "description": "已存在的 wiki 名称，相对 wiki 根目录、含 .md 扩展名，如 记忆系统.md；不要带 .lingxi/memory/wiki 前缀。"
                    },
                    "edits": {
                      "type": "array",
                      "minItems": 1,
                      "description": "本篇的局部改动，均基于改前原文定位；只改一处时传一项。",
                      "items": {
                        "type": "object",
                        "properties": {
                          "op": {
                            "type": "string",
                            "enum": ["REPLACE", "DELETE", "INSERT_BEFORE", "INSERT_AFTER"],
                            "description": "可省略：给了 newText 即 REPLACE，只给 oldText 即 DELETE；插入必须写 INSERT_BEFORE / INSERT_AFTER，方向无法从字段推断。"
                          },
                          "oldText": {
                            "type": "string",
                            "description": "仅 REPLACE / DELETE 使用：被替换或删除的原文片段，必须全文唯一。"
                          },
                          "anchor": {
                            "type": "string",
                            "description": "仅 INSERT_BEFORE / INSERT_AFTER 使用：插入位置的锚点片段，必须全文唯一；锚点是文本片段而非整行，需要独占一行时把换行写进 newText。"
                          },
                          "newText": {
                            "type": "string",
                            "description": "仅 REPLACE / INSERT_* 使用：替换或插入的新文本；DELETE 忽略此字段。"
                          }
                        }
                      }
                    }
                  },
                  "required": ["wikiName", "edits"]
                }
                """,
        concurrentPolicy = ConcurrentPolicy.SERIAL,
        hasSideEffects = true,
        maxOutput = 2_000,
        timeout = 30_000L)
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
        throwIf(argument.getEdits() == null || argument.getEdits().isEmpty(), "edits 不能为空，至少提供一处改动");

        MemoryWikiManager manager = managers.getObject();
        MemoryWikiManager.WriteOutcome outcome = manager.editWiki(toolExecution.getWorkspace(),
                argument.getWikiName(), argument.getEdits());
        return reportAssembler.assemble(toolExecution, manager, outcome);
    }

    private void throwIf(boolean condition, String err) {
        if (condition) throw new ClientException(err);
    }
}
