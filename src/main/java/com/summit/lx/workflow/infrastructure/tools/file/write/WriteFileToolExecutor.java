package com.summit.lx.workflow.infrastructure.tools.file.write;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.anno.Tool;
import com.summit.core.anno.type.*;
import com.summit.core.exception.OutWorkSpaceException;
import com.summit.core.runtime.workspace.Workspace;
import com.summit.core.runtime.workspace.WorkspaceFiles;
import com.summit.core.tool.*;
import com.summit.lx.sandbox_security.application.FileRuleMatcher;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.tools.application.port.ToolCatalog;
import com.summit.lx.shared.model.AgentPermissionMode;
import com.summit.lx.workflow.infrastructure.tools.arguments.ToolArgumentReader;
import com.summit.lx.workflow.infrastructure.tools.arguments.WriteFileRequest;
import com.summit.lx.workflow.infrastructure.tools.file.PathFileToolExecutor;
import com.summit.lx.workflow.infrastructure.tools.file.FileEditRecorder;
import com.summit.lx.workflow.infrastructure.tools.file.FileEditReport;
import com.summit.lx.workflow.infrastructure.tools.file.FileMutation;
import com.summit.lx.workflow.infrastructure.tools.file.edit.FileEditorResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.springframework.stereotype.Component;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Optional;

/**
 * 整文件写入：新建、全文替换、头插、追加，全都不需要锚点。
 *
 * <p>成立前提是文件真的落盘；登记在落盘之后，不能把没写进去的内容当成可回滚记录。</p>
 */
@Slf4j
@RequiredArgsConstructor
@Component
@Tool(
        id = ToolCatalog.WRITE_FILE,
        name = ToolCatalog.WRITE_FILE,
        executor = WriteFileToolExecutor.class,
        description = "Write a UTF-8 text file without any match anchor. CREATE writes a new file and fails when the path already exists; OVERRIDE replaces the whole content of an existing file; PREPEND puts `content` before the existing content; APPEND puts it after. PREPEND and APPEND insert `content` verbatim and add no line break, so include the leading or trailing newline yourself when the text must start on its own line. Missing parent directories are created. Use edit_file for partial edits inside a file. Returns a write summary.",
        parameters = @ObjectValue(
                properties = {
                        @ToolProperty(key = "type", value = @Value(
                                type = ValueType.STRING,
                                description = "CREATE writes a new file at the given path and fails if it already exists; OVERRIDE replaces the whole content of an existing file; PREPEND inserts content at the very beginning; APPEND inserts content at the very end.",
                                stringValue = @StringValue(enums = {"CREATE", "OVERRIDE", "PREPEND", "APPEND"}))),
                        @ToolProperty(key = "path", value = @Value(
                                type = ValueType.STRING,
                                description = "File path: a relative path resolves against the workspace root. A path outside the workspace is rejected unless the session runs with full access")),
                        @ToolProperty(key = "content", value = @Value(
                                type = ValueType.STRING,
                                description = "The full text to write, or the fragment to prepend/append. An explicit empty string is allowed for CREATE (empty file) and OVERRIDE (truncate); PREPEND and APPEND require non-empty content."))
                },
                required = {"type", "path", "content"}),
        concurrentPolicy = ConcurrentPolicy.SERIAL,
        hasSideEffects = true,
        maxOutput = 200,
        timeout = 30_000L)
public class WriteFileToolExecutor implements PathFileToolExecutor {
    /** 覆盖/追加前读取旧文本的体积上限：避免超大文件进入堆内存。 */
    private static final int MAX_OLD_BYTES = 4 * 1024 * 1024;

    private final ObjectMapper objectMapper;
    private final FileEditRecorder fileEditRecorder;

    /** 新建或改写文件。 */
    @Override
    public FileRuleMatcher.Operation fileOperation() {
        return FileRuleMatcher.Operation.WRITE;
    }

    @Override
    public @NonNull ToolExecuteResult execute(ToolExecution toolExecution) {
        String args = toolExecution.getArgs();
        try {
            WriteFileRequest request = ToolArgumentReader.read(args, WriteFileRequest.class);
            throwIf(request == null, "Write file arguments cannot be empty");
            throwIf(request.getPath() == null || request.getPath().isBlank(), "File path to write cannot be empty");
            throwIf(request.getType() == null || request.getType().isBlank(), "File write type cannot be empty");
            throwIf(request.getContent() == null, "content is required when writing a file; pass an explicit empty string to create an empty file");
            WriteType type = WriteType.fromString(request.getType());
            log.info("写入文件: path={}, type={}", request.getPath(), type);

            Workspace workspace = toolExecution.getWorkspace();
            // 边界与链接复核交给框架；必须在读旧内容之前拦，越界读本身就是信息泄露。
            Path target = AgentPermissionMode.from(toolExecution.getAttributes()).allowsOutsideWorkspace()
                    ? workspace.resolve(request.getPath())
                    : workspace.resolveInside(request.getPath());
            WorkspaceFiles files = workspace.bridge().files();
            Charset charset = StandardCharsets.UTF_8;

            // 存在性属于写入语义本身：CREATE 不许顶掉别人的文件，其余三种必须落在已有文件上。
            boolean existed = files.exists(target);
            throwIf(type == WriteType.CREATE && existed, "File already exists; use OVERRIDE to replace the full content or edit_file for partial edits");
            throwIf(type != WriteType.CREATE && !existed, "File does not exist; use CREATE to create a new file");
            String oldContent = null;
            if (existed) {
                Optional<byte[]> bounded = files.readBytes(target, MAX_OLD_BYTES);
                if (bounded.isEmpty()) {
                    throwIf(type != WriteType.OVERRIDE,
                            "File is too large to prepend or append: path=" + request.getPath() + ", exceeds limit of " + (MAX_OLD_BYTES / 1024 / 1024) + "MB");
                } else {
                    oldContent = new String(bounded.get(), charset);
                }
            }

            FileEditorResult writeResult = FileWriter.write(type, request.getContent(),
                    oldContent == null ? "" : oldContent);
            if (!writeResult.isSuccess()) {
                return ToolExecuteResult.err(writeResult.getErrMsg());
            }

            // 计算成功后才创建目录和写入，失败不得产生文件副作用。
            Path parent = target.getParent();
            if (parent != null && !files.exists(parent)) {
                files.createDirectories(parent);
            }
            String newContent = writeResult.getData().newContent();
            files.writeString(target, newContent, charset);

            FileEditReport report = fileEditRecorder.record(toolExecution, new FileMutation(
                    request.getPath(),
                    target.toAbsolutePath().normalize().toString(),
                    oldContent,
                    newContent,
                    writeResult.getData().ranges()));
            return ToolExecuteResult.success(objectMapper.writeValueAsString(report.summary()),
                    ToolResultType.NORMAL, report.metadata());

        } catch (OutWorkSpaceException outsideWorkspace) {
            return ToolExecuteResult.err("File writing is restricted to the workspace; switch to Full Access mode to modify files outside the project");
        } catch (Exception e) {
            return ToolExecuteResult.err("Failed to write file: " + e.getMessage());
        }
    }

    private void throwIf(boolean condition, String err) {
        if (condition) {
            throw new ClientException(err);
        }
    }
}