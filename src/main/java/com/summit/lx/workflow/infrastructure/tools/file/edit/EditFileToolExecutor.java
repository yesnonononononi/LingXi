package com.summit.lx.workflow.infrastructure.tools.file.edit;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.anno.Tool;
import com.summit.core.exception.OutWorkSpaceException;
import com.summit.core.runtime.workspace.Workspace;
import com.summit.core.runtime.workspace.WorkspaceFiles;
import com.summit.core.tool.*;
import com.summit.lx.sandbox_security.application.FileRuleMatcher;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.tools.application.port.ToolCatalog;
import com.summit.lx.shared.model.AgentPermissionMode;
import com.summit.lx.workflow.infrastructure.tools.arguments.EditFileRequest;
import com.summit.lx.workflow.infrastructure.tools.arguments.ToolArgumentReader;
import com.summit.lx.workflow.infrastructure.tools.file.PathFileToolExecutor;
import com.summit.lx.workflow.infrastructure.tools.file.FileEditRecorder;
import com.summit.lx.workflow.infrastructure.tools.file.FileEditReport;
import com.summit.lx.workflow.infrastructure.tools.file.FileMutation;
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
        description = "Edit an existing UTF-8 file atomically: each oldText or anchor must match exactly once in the ORIGINAL content, edits must not overlap, and a failed or conflicting edit writes nothing. Matching is fragment-level, not whole-line; CRLF equals LF; INSERT_* add no line break. Use write_file for new files.",
        parametersJsonSchema = """
                {
                  "type": "object",
                  "properties": {
                    "path": {
                      "type": "string",
                      "description": "File path; relative to the workspace root; absolute needs full access"
                    },
                    "edits": {
                      "type": "array",
                      "minItems": 1,
                      "description": "All changes to this file, each located in the original content.",
                      "items": {
                        "type": "object",
                        "properties": {
                          "op": {
                            "type": "string",
                            "enum": ["REPLACE", "DELETE", "INSERT_BEFORE", "INSERT_AFTER"],
                            "description": "Omit when oldText implies it (oldText+newText is REPLACE, oldText alone is DELETE); required for insertion."
                          },
                          "oldText": {
                            "type": "string",
                            "description": "Exact original text; required for REPLACE and DELETE."
                          },
                          "anchor": {
                            "type": "string",
                            "description": "Fragment an INSERT_* anchors on; required unless the file is empty."
                          },
                          "newText": {
                            "type": "string",
                            "description": "Required for REPLACE and INSERT_*; empty allowed for REPLACE, ignored for DELETE."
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
