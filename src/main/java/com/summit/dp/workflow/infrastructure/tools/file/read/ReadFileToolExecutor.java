package com.summit.dp.workflow.infrastructure.tools.file.read;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.anno.Tool;
import com.summit.core.anno.type.*;
import com.summit.core.exception.OutWorkSpaceException;
import com.summit.core.runtime.workspace.Workspace;
import com.summit.core.runtime.workspace.WorkspaceFiles;
import com.summit.core.tool.ConcurrentPolicy;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.dp.sandbox_security.application.FileRuleMatcher;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.tools.application.port.ToolCatalog;
import com.summit.dp.shared.model.AgentPermissionMode;
import com.summit.dp.workflow.infrastructure.tools.arguments.ReadFileRequest;
import com.summit.dp.workflow.infrastructure.tools.arguments.ToolArgumentReader;
import com.summit.dp.workflow.infrastructure.tools.file.PathFileToolExecutor;
import com.summit.dp.workflow.infrastructure.tools.file.Utf8Text;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.springframework.stereotype.Component;

import java.nio.charset.CharacterCodingException;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

@Slf4j
@Component
@Tool(
    id = ToolCatalog.READ_FILE,
    name = ToolCatalog.READ_FILE,
    executor = ReadFileToolExecutor.class,
    description = "Read a UTF-8 text file. Each returned line is prefixed with its 1-based line number as `N: content`, "
            + "and those numbers are what startLine/endLine accept, so the output can be re-read by range. "
            + "Binary files are rejected fast (use read_image for pictures); when the result ends with "
            + "`...[OUTPUT_TRUNCATED]...`, continue from the last visible line number with a startLine argument.",
    parameters = @ObjectValue(
        properties = {
            @ToolProperty(key = "path", value = @Value(
                type = ValueType.STRING,
                description = "File path: a relative path resolves against the workspace root. A path outside the workspace is rejected unless the session runs with full access")),
            @ToolProperty(key = "startLine", value = @Value(
                type = ValueType.INTEGER,
                description = "1-based first line to return, inclusive. Defaults to 1. Omit both bounds to read the entire file.",
                integerValue = @IntegerValue(minimum = 1))),
            @ToolProperty(key = "endLine", value = @Value(
                type = ValueType.INTEGER,
                description = "1-based last line to return, inclusive. Must not precede startLine. Defaults to the last line.",
                integerValue = @IntegerValue(minimum = 1)))
        },
        required = {"path"}),
    concurrentPolicy = ConcurrentPolicy.CONCURRENT,
    hasSideEffects = false,
    maxOutput = 10_000,
    timeout = 30_000L)
public class ReadFileToolExecutor implements PathFileToolExecutor {
    /** 超过这个体积的文本一律拒绝：一次读进上下文既撑爆预算，也读不完。 */
    private static final int MAX_BYTES = 4 * 1024 * 1024;

    private final ObjectMapper objectMapper;

    public ReadFileToolExecutor(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /** 只读打开文件。 */
    @Override
    public FileRuleMatcher.Operation fileOperation() {
        return FileRuleMatcher.Operation.READ;
    }

    @Override
    public @NonNull ToolExecuteResult execute(ToolExecution toolExecution) {
        try {
            ReadFileRequest request = ToolArgumentReader.read(toolExecution.getArgs(), ReadFileRequest.class);
            throwIf(request == null, "Read file arguments cannot be empty");
            throwIf(request.getPath() == null || request.getPath().isBlank(), "File path to read cannot be empty");
            int start = Objects.requireNonNullElse(request.getStartLine(), 1);
            int requestedEnd = Objects.requireNonNullElse(request.getEndLine(), Integer.MAX_VALUE);
            throwIf(start < 1, "Line numbers for reading files start at 1");
            throwIf(start > requestedEnd, "startLine cannot be greater than endLine");

            Workspace workspace = toolExecution.getWorkspace();
            // 越界读不需要任何能力，只有完全访问档例外；链接逃逸由框架 resolveInside 一并复核。
            Path path = AgentPermissionMode.from(toolExecution.getAttributes()).allowsOutsideWorkspace()
                    ? workspace.resolve(request.getPath())
                    : workspace.resolveInside(request.getPath());
            log.info("读取文件: path={}, startLine={}, endLine={}", path, request.getStartLine(), request.getEndLine());

            WorkspaceFiles files = workspace.bridge().files();
            // 有界读取先于一切解码：大文件在流阶段即被拦截，绝不整文件进堆。
            byte[] bytes = files.readBytes(path, MAX_BYTES).orElseThrow(() -> new ClientException(
                    "File is too large to read in full: path=" + request.getPath() + ", exceeds limit of " + (MAX_BYTES / 1024 / 1024) + "MB"));
            throwIf(Utf8Text.isBinary(bytes), "This is a binary file and cannot be read as text: path=" + request.getPath());
            List<String> lines = decodeUtf8(bytes, request.getPath()).lines().toList();
            if (lines.isEmpty()) {
                return ToolExecuteResult.success("");
            }
            throwIf(start > lines.size(), "startLine exceeds file length: file has " + lines.size() + " lines");

            int end = Math.min(requestedEnd, lines.size());
            StringBuilder numbered = new StringBuilder();
            for (int line = start; line <= end; line++) {
                if (!numbered.isEmpty()) {
                    numbered.append('\n');
                }
                // 行号与正文成对输出：模型据此改写 oldText 或带 startLine 回读，不必自己数行。
                numbered.append(line).append(": ").append(lines.get(line - 1));
            }
            return ToolExecuteResult.success(numbered.toString());
        } catch (OutWorkSpaceException outsideWorkspace) {
            return ToolExecuteResult.err("File reading is restricted to the workspace; switch to Full Access mode to read files outside the project");
        } catch (Exception e) {
            return ToolExecuteResult.err("Failed to read file: " + e.getMessage());
        }
    }

    private void throwIf(boolean condition, String err) {
        if (condition) {
            throw new ClientException(err);
        }
    }

    /** 文本判据与删除登记共用 {@link Utf8Text}：这里只负责把失败翻译成可执行的业务文案。 */
    private String decodeUtf8(byte[] bytes, String path) {
        try {
            return Utf8Text.decode(bytes);
        } catch (CharacterCodingException e) {
            throw new ClientException("File is not valid UTF-8 text; check its encoding: path=" + path);
        }
    }

}

