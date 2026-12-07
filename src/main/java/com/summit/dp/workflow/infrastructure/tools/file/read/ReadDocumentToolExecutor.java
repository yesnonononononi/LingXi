package com.summit.dp.workflow.infrastructure.tools.file.read;

import com.summit.core.anno.Tool;
import com.summit.core.anno.type.ObjectValue;
import com.summit.core.anno.type.ToolProperty;
import com.summit.core.anno.type.Value;
import com.summit.core.anno.type.ValueType;
import com.summit.core.exception.OutWorkSpaceException;
import com.summit.core.runtime.workspace.Workspace;
import com.summit.core.tool.ConcurrentPolicy;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.dp.sandbox_security.application.FileRuleMatcher;
import com.summit.dp.shared.utils.UploadRules;
import com.summit.dp.tools.application.port.ToolCatalog;
import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import com.summit.dp.workflow.infrastructure.document.DocumentExtractorRegistry;
import com.summit.dp.workflow.infrastructure.tools.arguments.ReadDocumentRequest;
import com.summit.dp.workflow.infrastructure.tools.arguments.ToolArgumentReader;
import com.summit.dp.workflow.infrastructure.tools.file.PathFileToolExecutor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Map;

/**
 * {@code read_document}：读取工作区（或完全访问档下的本机）文档并提取纯文本。
 *
 * <p>复用 {@link DocumentExtractorRegistry} 与 {@link UploadRules}，让模型在用户仅给出文档路径
 * 而未手动上传附件时也能直接读取 {@code .docx} / {@code .pptx} / {@code .xlsx} 内容，
 * 无需绕行终端脚本。</p>
 */
@Slf4j
@Component
@Tool(
    id = ToolCatalog.READ_DOCUMENT,
    name = ToolCatalog.READ_DOCUMENT,
    executor = ReadDocumentToolExecutor.class,
    description = "Read an Office document (.docx, .pptx, .xlsx) or UTF-8 text file and extract its plain text. "
            + "A relative path resolves against the workspace root; paths outside the workspace require full access permission. "
            + "Legacy OLE2 formats (.doc, .ppt, .xls) are not supported (ask the user to re-save as .docx/.pptx/.xlsx). "
            + "For line-numbered reading of plain text files, prefer read_file.",
    parameters = @ObjectValue(
        properties = {
            @ToolProperty(key = "path", value = @Value(
                type = ValueType.STRING,
                description = "Document path: a relative path resolves against the workspace root. A path outside the workspace is rejected unless the session runs with full access"))
        },
        required = {"path"}),
    concurrentPolicy = ConcurrentPolicy.READ_ONLY,
    maxOutput = 3_000,
    timeout = 30L)
public class ReadDocumentToolExecutor implements PathFileToolExecutor {

    /**
     * 提取字符预算，与注解上的 {@code maxOutput = 3_000}（token）同源。
     *
     * <p>框架会按 token 估算把工具输出截到 {@code maxOutput}，中英混排大致 3 字符/token，
     * 因此 9000 字符正好是「截断点附近」。用聊天输入上限（默认 20 万字符）当提取上限的话，
     * 等于先让 POI 拼出 20 万字符的字符串、再被框架砍到 9000 字符 —— 中间那 19 万纯属白干，
     * 还占着堆。要读更多请让调用方分段读取（本工具不做分页）。</p>
     */
    private static final int MAX_EXTRACT_CHARS = 9_000;

    private final DocumentExtractorRegistry extractorRegistry;

    public ReadDocumentToolExecutor(DocumentExtractorRegistry extractorRegistry) {
        this.extractorRegistry = extractorRegistry;
    }

    /**
     * 只读打开文件。
     *
     * <p>必须与 {@link com.summit.dp.workflow.infrastructure.tools.file.read.ReadFileToolExecutor} 同判据：
     * 两者都能读取 {@code TEXT_EXTENSIONS} 里的纯文本，少一处声明就等于给文件安全规则开一条旁路。</p>
     */
    @Override
    public FileRuleMatcher.Operation fileOperation() {
        return FileRuleMatcher.Operation.READ;
    }

    @Override
    public @NonNull ToolExecuteResult execute(ToolExecution toolExecution) {
        try {
            ReadDocumentRequest request = ToolArgumentReader.read(toolExecution.getArgs(), ReadDocumentRequest.class);
            if (request == null || request.getPath() == null || request.getPath().isBlank()) {
                return ToolExecuteResult.err("读取文档失败: 文档路径不能为空");
            }
            String displayPath = request.getPath().trim();
            Workspace workspace = toolExecution.getWorkspace();
            if (workspace == null) {
                return ToolExecuteResult.err("读取文档失败: 当前执行没有可用的工作区");
            }

            Map<String, Object> attributes = toolExecution.getAttributes() == null
                    ? Map.of() : toolExecution.getAttributes();
            Path target = AgentPermissionMode.from(attributes).allowsOutsideWorkspace()
                    ? workspace.resolve(displayPath)
                    : workspace.resolveInside(displayPath);
            log.info("读取文档: path={}", target);

            if (!Files.isRegularFile(target)) {
                return ToolExecuteResult.err("读取文档失败: 文档不存在或不是可读文件: " + displayPath);
            }
            UploadRules.ensureDocumentSize(Files.size(target));
            String ext = UploadRules.extractExtension(target.getFileName().toString());
            UploadRules.rejectIfLegacyOffice(ext);
            if (!extractorRegistry.supports(ext)) {
                return ToolExecuteResult.err("读取文档失败: 暂不支持的文档格式" + (ext.isEmpty() ? "" : ": ." + ext));
            }
            String extracted = extractorRegistry.extract(target, ext, MAX_EXTRACT_CHARS);
            if (extracted == null || extracted.isBlank()) {
                return ToolExecuteResult.success("文档未包含可提取的文本内容");
            }
            return ToolExecuteResult.success(extracted);
        } catch (OutWorkSpaceException outsideWorkspace) {
            return ToolExecuteResult.err("读取文档只能在工作区内进行，读取项目外文档请切换到完全访问档位");
        } catch (InvalidPathException invalidPath) {
            return ToolExecuteResult.err("读取文档失败: 文档路径格式不正确");
        } catch (Exception failure) {
            return ToolExecuteResult.err("读取文档失败: " + failure.getMessage());
        }
    }
}
