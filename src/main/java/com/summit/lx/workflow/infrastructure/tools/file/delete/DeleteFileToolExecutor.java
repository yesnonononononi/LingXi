package com.summit.lx.workflow.infrastructure.tools.file.delete;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.anno.Tool;
import com.summit.core.anno.type.ObjectValue;
import com.summit.core.anno.type.ToolProperty;
import com.summit.core.anno.type.Value;
import com.summit.core.anno.type.ValueType;
import com.summit.core.exception.OutWorkSpaceException;
import com.summit.core.runtime.workspace.Workspace;
import com.summit.core.runtime.workspace.WorkspaceFiles;
import com.summit.core.tool.ConcurrentPolicy;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.core.tool.ToolResultType;
import com.summit.lx.sandbox_security.application.FileRuleMatcher;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.tools.application.port.ToolCatalog;
import com.summit.lx.shared.model.AgentPermissionMode;
import com.summit.lx.workflow.infrastructure.tools.arguments.DeleteFileRequest;
import com.summit.lx.workflow.infrastructure.tools.arguments.ToolArgumentReader;
import com.summit.lx.workflow.infrastructure.tools.file.FileEditRecorder;
import com.summit.lx.workflow.infrastructure.tools.file.FileEditReport;
import com.summit.lx.workflow.infrastructure.tools.file.FileMutation;
import com.summit.lx.workflow.infrastructure.tools.file.PathFileToolExecutor;
import com.summit.lx.workflow.infrastructure.tools.file.Utf8Text;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 只删单个文件。
 *
 * <p>删除进改动记录把它记成「旧内容 → 空」（见 {@link FileMutation#deletion}）：删之前先读出全文，
 * 删完再登记 —— 反过来的话，没真的删掉却留下可重放记录，整条链的重放都会跑偏。
 * 读不出 UTF-8 文本的文件（二进制、非文本）删除照做、不登记：记录只认文本差异，
 * 为了能登记而改掉删除本身是本末倒置。</p>
 */
@Slf4j
@RequiredArgsConstructor
@Component
@Tool(
    id = ToolCatalog.DELETE_FILE,
    name = ToolCatalog.DELETE_FILE,
    executor = DeleteFileToolExecutor.class,
    description = "Delete one file from the workspace. Directories are rejected: empty directories would be removed "
            + "as a side effect of the file delete. Fails when the path does not exist, so a typo never reports success.",
    parameters = @ObjectValue(
        properties = {
            @ToolProperty(key = "path", value = @Value(
                type = ValueType.STRING,
                description = "File path: a relative path resolves against the workspace root. A path outside the workspace is rejected unless the session runs with full access"))
        },
        required = {"path"}),
    concurrentPolicy = ConcurrentPolicy.SERIAL,
    hasSideEffects = true,
    maxOutput = 200,
    timeout = 30_000L)
public class DeleteFileToolExecutor implements PathFileToolExecutor {
    private final ObjectMapper objectMapper;
    private final FileEditRecorder fileEditRecorder;

    /** 删除文件。 */
    @Override
    public FileRuleMatcher.Operation fileOperation() {
        return FileRuleMatcher.Operation.DELETE;
    }

    @Override
    public @NonNull ToolExecuteResult execute(ToolExecution toolExecution) {
        try {
            DeleteFileRequest request = ToolArgumentReader.read(toolExecution.getArgs(), DeleteFileRequest.class);
            throwIf(request == null, "Delete file arguments cannot be empty");
            throwIf(request.getPath() == null || request.getPath().isBlank(), "File path to delete cannot be empty");

            Workspace workspace = toolExecution.getWorkspace();
            // 边界与链接复核交给框架，与 edit/search 同一判据，不能各写一套。
            Path target = AgentPermissionMode.from(toolExecution.getAttributes()).allowsOutsideWorkspace()
                    ? workspace.resolve(request.getPath())
                    : workspace.resolveInside(request.getPath());
            WorkspaceFiles files = workspace.bridge().files();
            throwIf(!files.exists(target), "File to delete does not exist: " + request.getPath());
            
            throwIf(isDirectory(files, target), "delete_file only accepts files, not directories: " + request.getPath());
            log.info("删除文件: path={}", target);

            String absolutePath = target.toAbsolutePath().normalize().toString();
            // 旧内容必须在删除之前读：登记要拿它算「整份内容被拿掉」的差异。
            String oldContent = this.readText(files, target);
            files.deleteFile(target);

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("path", absolutePath);
            payload.put("deleted", true);
            if (oldContent == null) {
                return ToolExecuteResult.success(objectMapper.writeValueAsString(payload));
            }
            FileEditReport report = fileEditRecorder.record(toolExecution,
                    FileMutation.deletion(request.getPath(), absolutePath, oldContent));
            // 登记成功才给行数：没登上的记录算不出删除行数，给 +0 −0 就是编数字。
            if (report.recordId() != null) {
                payload.put("plusLines", report.plusLines());
                payload.put("minusLines", report.minusLines());
            }
            return ToolExecuteResult.success(objectMapper.writeValueAsString(payload),
                    ToolResultType.NORMAL, report.metadata());
        } catch (OutWorkSpaceException outsideWorkspace) {
            return ToolExecuteResult.err("File deletion is restricted to the workspace; switch to Full Access mode to delete files outside the project");
        } catch (Exception e) {
            return ToolExecuteResult.err("Failed to delete file: " + e.getMessage());
        }
    }

    /** 判定目录只能用 list：它在文件上抛 NotDirectoryException，在目录上正常返回。 */
    private boolean isDirectory(WorkspaceFiles files, Path target) throws IOException {
        try {
            files.list(target);
            return true;
        } catch (NotDirectoryException expected) {
            return false;
        }
    }

    /**
     * 删除前读全文；读不出来（二进制、非 UTF-8）返回 {@code null}，调用方据此跳过登记。
     *
     * <p>文本判据用读取工具那一份（{@link Utf8Text}），不在这里另写一套。
     * 「记不了差异」也不能升级成「删不掉文件」：能删的东西比能记的东西多得多。</p>
     */
    /** 删除前登记文本差异的体积上限：大文件直接跳过快照登记，不阻塞删除也不撑爆堆内存。 */
    private static final int MAX_TEXT_BYTES = 4 * 1024 * 1024;

    private String readText(WorkspaceFiles files, Path target) {
        try {
            byte[] bytes = files.readBytes(target, MAX_TEXT_BYTES).orElse(null);
            if (bytes == null) {
                log.debug("删除的文件超过文本差异上限，跳过改动登记: path={}, limit={}", target, MAX_TEXT_BYTES);
                return null;
            }
            return Utf8Text.isBinary(bytes) ? null : Utf8Text.decode(bytes);
        } catch (IOException | RuntimeException unreadable) {
            log.debug("删除的文件读不出文本，不登记改动: path={}, reason={}", target, unreadable.getMessage());
            return null;
        }
    }

    private void throwIf(boolean condition, String err) {
        if (condition) {
            throw new ClientException(err);
        }
    }

}
