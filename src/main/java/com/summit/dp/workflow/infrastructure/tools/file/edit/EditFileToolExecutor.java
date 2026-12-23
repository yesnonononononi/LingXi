package com.summit.dp.workflow.infrastructure.tools.file.edit;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.anno.Tool;
import com.summit.core.exception.OutWorkSpaceException;
import com.summit.core.runtime.workspace.Workspace;
import com.summit.core.runtime.workspace.WorkspaceFiles;
import com.summit.core.tool.*;
import com.summit.dp.sandbox_security.application.FileRuleMatcher;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.tools.application.port.ToolCatalog;
import com.summit.dp.shared.model.AgentPermissionMode;
import com.summit.dp.workflow.infrastructure.tools.arguments.EditFileRequest;
import com.summit.dp.workflow.infrastructure.tools.arguments.ToolArgumentReader;
import com.summit.dp.workflow.infrastructure.tools.file.PathFileToolExecutor;
import com.summit.dp.workflow.infrastructure.tools.file.FileEditRecorder;
import com.summit.dp.workflow.infrastructure.tools.file.FileEditReport;
import com.summit.dp.workflow.infrastructure.tools.file.FileMutation;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.springframework.stereotype.Component;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

/**
 * 只在已有文件里做局部编辑：新建与整文件写入归 {@code write_file}。
 *
 * <p>必须先写文件再登记；摘要随工具结束事件发布，不能另发第二份编辑事件。</p>
 *
 * <p>入参只校验解析层面的事（路径非空），每处编辑的语义校验全部交给 {@link FileEditor}：
 * type、newText、anchor 的判据只有一处，错误文案不会两处漂移。</p>
 */
@Slf4j
@RequiredArgsConstructor
@Component
@Tool(
        id = ToolCatalog.EDIT_FILE,
        name = ToolCatalog.EDIT_FILE,
        executor = EditFileToolExecutor.class,
        description = "Edit an existing UTF-8 text file at one or more places in a single call: put every change to the same file into `edits`. Each edit names its change with an optional `op`: oldText with newText is REPLACE, oldText alone is DELETE, and anchor with newText requires an explicit INSERT_BEFORE or INSERT_AFTER because no field states the direction. Each edit locates its oldText or anchor in the ORIGINAL file (before any edit in this call is applied), so edits must not depend on each other and their regions must not overlap. Every oldText/anchor must match exactly once. The call is atomic: if any edit fails to match or conflicts, nothing is written and all failures are reported together. LF and CRLF are equivalent for matching; all other characters must match exactly. `anchor` and `oldText` match a text fragment, not a whole line: INSERT_* place `newText` immediately before/after the matched fragment and add no line break, so include the newline in `newText` yourself when inserting a whole line. New text follows the local line ending, while untouched content is preserved. The file must already exist and is never created here: use write_file for a new file, a full-content replacement, or a prepend/append without an anchor. Returns an edit summary.",
        parametersJsonSchema = """
                {
                  "type": "object",
                  "properties": {
                    "path": {
                      "type": "string",
                      "description": "File path: a relative path resolves against the workspace root. A path outside the workspace is rejected unless the session runs with full access"
                    },
                    "edits": {
                      "type": "array",
                      "minItems": 1,
                      "description": "Changes to apply to this file, all located in the original content. Use one item for a single change.",
                      "items": {
                        "type": "object",
                        "properties": {
                          "op": {
                            "type": "string",
                            "enum": ["REPLACE", "DELETE", "INSERT_BEFORE", "INSERT_AFTER"],
                            "description": "Optional. Omit it when oldText states the intent: oldText with newText is REPLACE, oldText alone is DELETE. Required for insertion: anchor with newText has no inferable direction."
                          },
                          "oldText": {
                            "type": "string",
                            "description": "Exact original text, required for REPLACE and DELETE. Must match exactly once."
                          },
                          "anchor": {
                            "type": "string",
                            "description": "The text fragment an INSERT_* edit anchors on. Must match exactly once. Required for INSERT_* unless the target file is empty."
                          },
                          "newText": {
                            "type": "string",
                            "description": "Required for REPLACE and INSERT_*. An explicit empty string is allowed for REPLACE. Ignored for DELETE."
                          }
                        }
                      }
                    }
                  },
                  "required": ["path", "edits"]
                }
                """,
        concurrentPolicy = ConcurrentPolicy.SERIAL,
        hasSideEffects = true,
        maxOutput = 200,
        timeout = 30_000L)
public class EditFileToolExecutor implements PathFileToolExecutor {
    /** 超过这个体积的文本拒绝在线整文件编辑：避免将超大文件读入堆内存。 */
    private static final int MAX_BYTES = 4 * 1024 * 1024;

    private final ObjectMapper objectMapper;
    private final FileEditRecorder fileEditRecorder;

    /** 改写已有文件。 */
    @Override
    public FileRuleMatcher.Operation fileOperation() {
        return FileRuleMatcher.Operation.WRITE;
    }

    @Override
    public @NonNull ToolExecuteResult execute(ToolExecution toolExecution) {
        String args = toolExecution.getArgs();
        try {
            EditFileRequest request = ToolArgumentReader.read(args, EditFileRequest.class);
            throwIf(request == null, "Edit file arguments cannot be empty");
            throwIf(request.getPath() == null || request.getPath().isBlank(), "File path to edit cannot be empty");
            // 参数闸门先于任何碰盘动作：参数写错时不该被一句「文件不存在」堵回去。
            String invalidArguments = FileEditor.validateArguments(request.getEdits());
            if (invalidArguments != null) {
                return ToolExecuteResult.err(invalidArguments);
            }
            log.info("编辑文件: path={}, edits={}", request.getPath(),
                    request.getEdits() == null ? 0 : request.getEdits().size());

            Workspace workspace = toolExecution.getWorkspace();
            // 边界与链接复核交给框架；必须在读旧内容之前拦，越界读本身就是信息泄露。
            Path target = AgentPermissionMode.from(toolExecution.getAttributes()).allowsOutsideWorkspace()
                    ? workspace.resolve(request.getPath())
                    : workspace.resolveInside(request.getPath());
            WorkspaceFiles files = workspace.bridge().files();
            Charset charset = StandardCharsets.UTF_8;
            // 不存在就明确指路：编造空内容会让「打错路径」变成「悄悄新建一个文件」。
            throwIf(!files.exists(target), "File does not exist; use write_file to create a new file");
            byte[] rawOld = files.readBytes(target, MAX_BYTES).orElseThrow(() -> new ClientException(
                    "File is too large for inline editing: path=" + request.getPath() + ", exceeds limit of " + (MAX_BYTES / 1024 / 1024) + "MB"));
            String oldContent = new String(rawOld, charset);

            FileEditorResult editRes = FileEditor.edit(request.getEdits(), oldContent);
            if (!editRes.isSuccess()) {
                return ToolExecuteResult.err(editRes.getErrMsg());
            }

            // 定位成功后才能创建目录和写入，失败不得产生文件副作用。
            Path parent = target.getParent();
            if (parent != null && !files.exists(parent)) {
                files.createDirectories(parent);
            }
            String newContent = editRes.getData().newContent();
            files.writeString(target, newContent, charset);

            FileEditReport report = fileEditRecorder.record(toolExecution, new FileMutation(
                    request.getPath(),
                    target.toAbsolutePath().normalize().toString(),
                    oldContent,
                    newContent,
                    editRes.getData().ranges()));
            return ToolExecuteResult.success(objectMapper.writeValueAsString(report.summary()),
                    ToolResultType.NORMAL, report.metadata());

        } catch (OutWorkSpaceException outsideWorkspace) {
            return ToolExecuteResult.err("File editing is restricted to the workspace; switch to Full Access mode to modify files outside the project");
        } catch (Exception e) {
            return ToolExecuteResult.err("Failed to edit file: " + e.getMessage());
        }
    }

    private void throwIf(boolean condition, String err) {
        if (condition) {
            throw new ClientException(err);
        }
    }
}
