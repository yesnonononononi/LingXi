package com.summit.dp.workflow.infrastructure.tools.file.read;

import com.summit.core.agent.Image;
import com.summit.core.anno.Tool;
import com.summit.core.anno.type.IntegerValue;
import com.summit.core.anno.type.ObjectValue;
import com.summit.core.anno.type.StringValue;
import com.summit.core.anno.type.ToolProperty;
import com.summit.core.anno.type.Value;
import com.summit.core.anno.type.ValueType;
import com.summit.core.exception.OutWorkSpaceException;
import com.summit.core.runtime.workspace.Workspace;
import com.summit.core.tool.ConcurrentPolicy;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.core.tool.ToolImage;
import com.summit.core.tool.ToolResultType;
import com.summit.dp.execution.ExecutionAttributes;
import com.summit.dp.sandbox_security.application.FileRuleMatcher;
import com.summit.dp.session.application.port.SessionAttachmentStore;
import com.summit.dp.session.application.port.SessionAttachmentStore.AttachmentFile;
import com.summit.dp.shared.utils.UploadRules;
import com.summit.dp.tools.application.port.ToolCatalog;
import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import com.summit.dp.workflow.infrastructure.document.DocumentExtractorRegistry;
import com.summit.dp.workflow.infrastructure.document.PdfDocumentReader;
import com.summit.dp.workflow.infrastructure.tools.arguments.ReadDocumentRequest;
import com.summit.dp.workflow.infrastructure.tools.arguments.ToolArgumentReader;
import com.summit.dp.workflow.infrastructure.tools.file.PathFileToolExecutor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * {@code read_document}：读取工作区文档或会话附件（Office、PDF、UTF-8 文本）。
 *
 * <p>PDF 通过 {@link PdfDocumentReader} 按页提取文本或按页渲染成会话缓存图片（交由
 * {@code ImageInjectionInterceptor} 在下一轮模型调用前注入），避免整本全文或原件 Base64
 * 撑爆上下文预算。</p>
 */
@Slf4j
@Component
@Tool(
    id = ToolCatalog.READ_DOCUMENT,
    name = ToolCatalog.READ_DOCUMENT,
    executor = ReadDocumentToolExecutor.class,
    description = "Read a document (.docx, .pptx, .xlsx, .pdf) or UTF-8 text file. "
            + "Provide either `path` (a workspace file; paths outside the workspace require full access permission) "
            + "or `attachmentId` (an uploaded session attachment ID from the user message). "
            + "For PDF files, read by page range using `startPage` (1-based, default 1) and optional `endPage`: "
            + "`mode=\"text\"` (default) extracts paginated plain text, while `mode=\"images\"` renders pages as images "
            + "that travel with this tool round (requires a vision-capable model; use for scanned pages, figures, or complex layouts). "
            + "Legacy OLE2 formats (.doc, .ppt, .xls) are not supported (ask the user to re-save as .docx/.pptx/.xlsx). "
            + "For line-numbered reading of plain text files, prefer read_file.",
    parameters = @ObjectValue(
        properties = {
            @ToolProperty(key = "path", value = @Value(
                type = ValueType.STRING,
                description = "Document path: a relative path resolves against the workspace root. A path outside the workspace is rejected unless the session runs with full access. Mutually exclusive with attachmentId")),
            @ToolProperty(key = "attachmentId", value = @Value(
                type = ValueType.STRING,
                description = "Session attachment ID referenced in the user message (used for uploaded PDFs outside the workspace). Mutually exclusive with path")),
            @ToolProperty(key = "startPage", value = @Value(
                type = ValueType.INTEGER,
                description = "PDF only: 1-based inclusive start page, defaults to 1",
                integerValue = @IntegerValue(minimum = 1))),
            @ToolProperty(key = "endPage", value = @Value(
                type = ValueType.INTEGER,
                description = "PDF only: 1-based inclusive end page. Defaults to startPage plus the per-call page limit",
                integerValue = @IntegerValue(minimum = 1))),
            @ToolProperty(key = "mode", value = @Value(
                type = ValueType.STRING,
                description = "PDF only: `text` (default) extracts paginated plain text; `images` renders pages as images that travel with this tool round (requires vision model)",
                stringValue = @StringValue(enums = {"text", "images"})))
        }),
    concurrentPolicy = ConcurrentPolicy.CONCURRENT,
    hasSideEffects = false,
    maxOutput = 3_000,
    timeout = 30_000L)
public class ReadDocumentToolExecutor implements PathFileToolExecutor {

    /**
     * 提取字符预算，与注解上的 {@code maxOutput = 3_000}（token）同源。
     *
     * <p>框架会按 token 估算把工具输出截到 {@code maxOutput}，中英混排大致 3 字符/token，
     * 因此 9000 字符正好是「截断点附近」。</p>
     */
    private static final int MAX_EXTRACT_CHARS = 9_000;

    /** PDF 页面读取方式：注解 schema 的 {@code enums} 与执行分支共用这一个真源。 */
    private enum PdfReadMode {
        TEXT, IMAGES;

        /** 缺省按 {@code text}；无法识别返回 {@code null}，由调用方按各自语义报错。 */
        static @Nullable PdfReadMode parse(@Nullable String raw) {
            String mode = trimToNull(raw);
            if (mode == null) {
                return TEXT;
            }
            return switch (mode.toLowerCase(Locale.ROOT)) {
                case "text" -> TEXT;
                case "images" -> IMAGES;
                default -> null;
            };
        }
    }

    private final DocumentExtractorRegistry extractorRegistry;
    private final PdfDocumentReader pdfReader;
    private final SessionAttachmentStore sessionAttachments;

    public ReadDocumentToolExecutor(DocumentExtractorRegistry extractorRegistry,
                                    PdfDocumentReader pdfReader,
                                    SessionAttachmentStore sessionAttachments) {
        this.extractorRegistry = extractorRegistry;
        this.pdfReader = pdfReader;
        this.sessionAttachments = sessionAttachments;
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
            if (request == null) {
                return ToolExecuteResult.err("读取文档失败: 请提供 path 或 attachmentId");
            }
            String pathArg = trimToNull(request.getPath());
            String attachmentId = trimToNull(request.getAttachmentId());
            if (pathArg == null && attachmentId == null) {
                return ToolExecuteResult.err("读取文档失败: 请提供 path 或 attachmentId");
            }
            if (pathArg != null && attachmentId != null) {
                return ToolExecuteResult.err("读取文档失败: path 与 attachmentId 不能同时指定，请二选一");
            }

            Map<String, Object> attributes = toolExecution.getAttributes() == null
                    ? Map.of() : toolExecution.getAttributes();
            ResolvedTarget target = attachmentId != null
                    ? resolveAttachment(attributes, attachmentId)
                    : resolveWorkspacePath(toolExecution.getWorkspace(), attributes, pathArg);

            if (UploadRules.isPdfExtension(target.extension())) {
                PdfReadMode mode = PdfReadMode.parse(request.getMode());
                if (mode == null) {
                    return ToolExecuteResult.err("读取 PDF 失败: 不支持的 mode \"" + trimToNull(request.getMode())
                            + "\"，仅支持 text 或 images");
                }
                return readPdf(target, mode, request, attributes);
            }
            if (PdfReadMode.parse(request.getMode()) == PdfReadMode.IMAGES) {
                return ToolExecuteResult.err("读取文档失败: 只有 PDF 文档支持 mode=\"images\"");
            }
            if (!extractorRegistry.supports(target.extension())) {
                return ToolExecuteResult.err("读取文档失败: 暂不支持的文档格式"
                        + (target.extension().isEmpty() ? "" : ": ." + target.extension()));
            }
            String extracted = extractorRegistry.extract(target.file(), target.extension(), MAX_EXTRACT_CHARS);
            if (extracted == null || extracted.isBlank()) {
                return ToolExecuteResult.success("文档未包含可提取的文本内容");
            }
            return ToolExecuteResult.success(extracted);
        } catch (RejectedRead rejected) {
            return ToolExecuteResult.err(rejected.getMessage());
        } catch (OutWorkSpaceException outsideWorkspace) {
            return ToolExecuteResult.err("读取文档只能在工作区内进行，读取项目外文档请切换到完全访问档位");
        } catch (InvalidPathException invalidPath) {
            return ToolExecuteResult.err("读取文档失败: 文档路径格式不正确");
        } catch (Exception failure) {
            return ToolExecuteResult.err("读取文档失败: " + failure.getMessage());
        }
    }

    private ResolvedTarget resolveAttachment(Map<String, Object> attributes, String attachmentId) throws Exception {
        Long sessionId = ExecutionAttributes.readLong(attributes, ExecutionAttributes.SESSION_ID);
        if (sessionId == null) {
            throw new RejectedRead("读取文档失败: 会话标识缺失，无法定位会话附件");
        }
        AttachmentFile located = sessionAttachments.locate(sessionId, attachmentId)
                .orElseThrow(() -> new RejectedRead("读取文档失败: 会话附件不存在或已失效: " + attachmentId));
        Path file = located.path();
        if (!Files.isRegularFile(file)) {
            throw new RejectedRead("读取文档失败: 会话附件不存在或不可读: " + located.meta().name());
        }
        UploadRules.ensureDocumentSize(Files.size(file));
        String ext = located.meta().extension();
        log.info("读取会话附件文档: sessionId={}, attachmentId={}, name={}", sessionId, attachmentId, located.meta().name());
        return new ResolvedTarget(file, ext, located.meta().name());
    }

    private ResolvedTarget resolveWorkspacePath(@Nullable Workspace workspace,
                                                Map<String, Object> attributes,
                                                String displayPath) throws Exception {
        if (workspace == null) {
            throw new RejectedRead("读取文档失败: 当前执行没有可用的工作区");
        }
        Path target = AgentPermissionMode.from(attributes).allowsOutsideWorkspace()
                ? workspace.resolve(displayPath)
                : workspace.resolveInside(displayPath);
        log.info("读取工作区文档: path={}", target);
        if (!Files.isRegularFile(target)) {
            throw new RejectedRead("读取文档失败: 文档不存在或不是可读文件: " + displayPath);
        }
        UploadRules.ensureDocumentSize(Files.size(target));
        String ext = UploadRules.extractExtension(target.getFileName().toString());
        UploadRules.rejectIfLegacyOffice(ext);
        return new ResolvedTarget(target, ext, displayPath);
    }

    private ToolExecuteResult readPdf(ResolvedTarget target,
                                      PdfReadMode mode,
                                      ReadDocumentRequest request,
                                      Map<String, Object> attributes) {
        int startPage = request.getStartPage() == null ? 1 : request.getStartPage();
        return mode == PdfReadMode.IMAGES
                ? readPdfImages(target, startPage, request.getEndPage(), attributes)
                : readPdfText(target, startPage, request.getEndPage());
    }

    private ToolExecuteResult readPdfText(ResolvedTarget target, int startPage, @Nullable Integer endPage) {
        PdfDocumentReader.PdfTextResult result = pdfReader.readText(
                target.file(), startPage, endPage, MAX_EXTRACT_CHARS);
        StringBuilder sb = new StringBuilder();
        sb.append("《").append(target.displayName()).append("》第 ")
                .append(result.startPage()).append("-").append(result.endPage())
                .append(" 页（共 ").append(result.totalPages()).append(" 页）");
        if (!result.text().isBlank()) {
            sb.append("\n\n").append(result.text());
        }
        if (result.sparse()) {
            sb.append("\n\n[提示: 当前页提取到的有效文本极少，可能是扫描件或图表页；若模型支持视觉，可改用 mode=\"images\" 按页看图]");
        }
        if (result.truncated()) {
            sb.append("\n\n[提示: 输出已达单次字符上限并截断，请缩小 startPage/endPage 页码范围后继续读取]");
        } else if (result.endPage() < result.totalPages()) {
            sb.append("\n\n[提示: 后续还有第 ").append(result.endPage() + 1)
                    .append("-").append(result.totalPages()).append(" 页，可继续分页读取]");
        }
        return ToolExecuteResult.success(sb.toString());
    }

    private ToolExecuteResult readPdfImages(ResolvedTarget target,
                                            int startPage,
                                            @Nullable Integer endPage,
                                            Map<String, Object> attributes) {
        if (!Boolean.TRUE.equals(attributes.get(ExecutionAttributes.MODEL_VISION))) {
            return ToolExecuteResult.err("读取 PDF 图片失败: 当前模型不支持图片输入，请改用 mode=\"text\" 提取文本或切换视觉模型");
        }
        Long sessionId = ExecutionAttributes.readLong(attributes, ExecutionAttributes.SESSION_ID);
        if (sessionId == null) {
            return ToolExecuteResult.err("读取 PDF 图片失败: 会话标识缺失，无法缓存页面图片");
        }
        PdfDocumentReader.PdfImageResult rendered = pdfReader.renderImages(
                target.file(), sessionId, target.displayName(), startPage, endPage);
        List<Map<String, Object>> imageEntries = new ArrayList<>(rendered.pages().size());
        for (PdfDocumentReader.RenderedPage page : rendered.pages()) {
            Map<String, Object> entry = new HashMap<>();
            entry.put("imageId", page.imageId());
            entry.put("ext", page.ext());
            entry.put("mimeType", page.mimeType());
            entry.put("width", page.width());
            entry.put("height", page.height());
            entry.put("path", page.label());
            imageEntries.add(Map.copyOf(entry));
        }
        StringBuilder receipt = new StringBuilder();
        receipt.append("已将《").append(target.displayName()).append("》第 ")
                .append(rendered.startPage()).append("-").append(rendered.endPage())
                .append(" 页（共 ").append(rendered.totalPages())
                .append(" 页）渲染为图片，随本次结果一并送达模型。");
        if (rendered.endPage() < rendered.totalPages()) {
            receipt.append("\n[提示: 后续还有第 ").append(rendered.endPage() + 1)
                    .append("-").append(rendered.totalPages()).append(" 页，可继续分页读取]");
        }
        return ToolExecuteResult.success(receipt.toString(), ToolResultType.NORMAL,
                        Map.of("images", List.copyOf(imageEntries)))
                .withImages(rendered.pages().stream()
                        .map(page -> ToolImage.of(
                                Image.from(Base64.getEncoder().encodeToString(page.data()), page.mimeType()),
                                page.label()))
                        .toList());
    }

    private static @Nullable String trimToNull(@Nullable String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private record ResolvedTarget(Path file, String extension, String displayName) {
    }

    private static final class RejectedRead extends RuntimeException {
        private RejectedRead(String message) {
            super(message, null, false, false);
        }
    }
}
