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
        description = "Edit an existing project memory wiki in place without rewriting the full document (use write_wiki to create or overwrite a whole file). "
                + "op is optional per edit: providing newText implies REPLACE (replace oldText with newText), providing only oldText implies DELETE (remove oldText); insertions must specify op as INSERT_BEFORE or INSERT_AFTER (insert newText before/after anchor) since direction cannot be inferred. "
                + "Batch multiple edits to the same wiki in edits: each edit is located against the original content, must not overlap, and must match uniquely across the file; "
                + "if any edit fails, nothing is written and all failures are reported together. "
                + "Insertions do not add newlines automatically; include newlines in newText when needed. Returns a write summary, line diff counts, and capacity warnings.",
        executor = EditWikiToolExecutor.class,
        parametersJsonSchema = """
                {
                  "type": "object",
                  "properties": {
                    "wikiName": {
                      "type": "string",
                      "description": "Existing wiki name relative to the wiki root with .md extension, e.g. memory-system.md; do not include the .lingxi/memory/wiki prefix."
                    },
                    "edits": {
                      "type": "array",
                      "minItems": 1,
                      "description": "Targeted edits for this wiki, all located against the original content; pass a single item for one edit.",
                      "items": {
                        "type": "object",
                        "properties": {
                          "op": {
                            "type": "string",
                            "enum": ["REPLACE", "DELETE", "INSERT_BEFORE", "INSERT_AFTER"],
                            "description": "Optional: providing newText implies REPLACE, providing only oldText implies DELETE; insertions must explicitly specify INSERT_BEFORE or INSERT_AFTER."
                          },
                          "oldText": {
                            "type": "string",
                            "description": "For REPLACE / DELETE only: exact original text snippet to replace or delete; must match uniquely across the file."
                          },
                          "anchor": {
                            "type": "string",
                            "description": "For INSERT_BEFORE / INSERT_AFTER only: unique anchor snippet; anchor is a text snippet rather than a full line—include newlines in newText if a separate line is needed."
                          },
                          "newText": {
                            "type": "string",
                            "description": "For REPLACE / INSERT_* only: replacement or inserted text; ignored for DELETE."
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
            return ToolExecuteResult.err("Failed to edit memory wiki: " + error.getMessage());
        }
    }

    private ToolExecuteResult edit(ToolExecution toolExecution) throws IOException {
        throwIf(ExecutionAttributes.readString(toolExecution.getAttributes(), ExecutionAttributes.CWD) == null,
                "No project workspace is bound to this session, so project memory wiki cannot be edited; you can continue the conversation without selecting a workspace");

        EditWikiArgument argument = ToolArgumentReader.read(toolExecution.getArgs(), EditWikiArgument.class);
        throwIf(argument.getWikiName() == null || argument.getWikiName().isBlank(), "wikiName must not be blank");
        throwIf(argument.getEdits() == null || argument.getEdits().isEmpty(), "edits must not be empty; provide at least one edit");

        MemoryWikiManager manager = managers.getObject();
        MemoryWikiManager.WriteOutcome outcome = manager.editWiki(toolExecution.getWorkspace(),
                argument.getWikiName(), argument.getEdits());
        return reportAssembler.assemble(toolExecution, manager, outcome);
    }

    private void throwIf(boolean condition, String err) {
        if (condition) throw new ClientException(err);
    }
}
