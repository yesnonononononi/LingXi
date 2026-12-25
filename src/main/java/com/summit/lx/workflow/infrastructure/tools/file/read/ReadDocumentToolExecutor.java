package com.summit.lx.workflow.infrastructure.tools.file.read;

import com.summit.core.agent.Image;
import com.summit.core.anno.Tool;
import com.summit.core.anno.type.IntegerValue;
import com.summit.core.anno.type.ObjectValue;
import com.summit.core.anno.type.StringValue;
import com.summit.core.anno.type.ToolProperty;
import com.summit.core.anno.type.Value;
import com.summit.core.anno.type.ValueType;
import com.summit.core.compact.Tokenizer;
import com.summit.core.exception.OutWorkSpaceException;
import com.summit.core.runtime.workspace.Workspace;
import com.summit.core.tool.ConcurrentPolicy;
import com.summit.core.tool.ToolDefinition;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.core.tool.ToolImage;
import com.summit.core.tool.ToolResultType;
import com.summit.harness.net.openai.OpenAiTokenizer;
import com.summit.runtime.conversation.DefaultTokenizer;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.sandbox_security.application.FileRuleMatcher;
import com.summit.lx.session.application.port.SessionAttachmentStore;
import com.summit.lx.session.application.port.SessionAttachmentStore.AttachmentFile;
import com.summit.lx.shared.utils.UploadRules;
import com.summit.lx.tools.application.port.ToolCatalog;
import com.summit.lx.shared.model.AgentPermissionMode;
import com.summit.lx.workflow.infrastructure.document.DocumentExtractResult;
import com.summit.lx.workflow.infrastructure.document.DocumentExtractorRegistry;
import com.summit.lx.workflow.infrastructure.document.DocumentWindowRequest;
import com.summit.lx.workflow.infrastructure.document.PdfDocumentReader;
import com.summit.lx.workflow.infrastructure.tools.arguments.ReadDocumentRequest;
import com.summit.lx.workflow.infrastructure.tools.arguments.ToolArgumentReader;
import com.summit.lx.workflow.infrastructure.tools.file.PathFileToolExecutor;
import lombok.Builder;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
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
import java.util.function.IntFunction;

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
            + "For PDF and PPTX files, read by page or slide range using `startPage` (1-based, default 1) and optional `endPage`. "
            + "For PDF files, `mode=\"text\"` (default) extracts paginated plain text, while `mode=\"images\"` renders pages as images "
            + "that travel with this tool round (requires a vision-capable model; use for scanned pages, figures, or complex layouts). "
            + "When output is truncated, continue with `startLine` (1-based) for text/Office/single oversized PDF pages, "
            + "or advance `startPage` for multi-page PDF/PPTX. For .xlsx files, pass optional `sheet` to read one worksheet directly. "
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
                description = "PDF and PPTX only: 1-based inclusive start page/slide, defaults to 1",
                integerValue = @IntegerValue(minimum = 1))),
            @ToolProperty(key = "endPage", value = @Value(
                type = ValueType.INTEGER,
                description = "PDF and PPTX only: 1-based inclusive end page/slide. For PDF, defaults to startPage plus the per-call page limit",
                integerValue = @IntegerValue(minimum = 1))),
            @ToolProperty(key = "startLine", value = @Value(
                type = ValueType.INTEGER,
                description = "1-based start line for continuing truncated reads of .docx/.pptx/.xlsx/text documents or a single oversized PDF page in text mode",
                integerValue = @IntegerValue(minimum = 1))),
            @ToolProperty(key = "sheet", value = @Value(
                type = ValueType.STRING,
                description = "XLSX only: exact worksheet name to read directly")),
            @ToolProperty(key = "mode", value = @Value(
                type = ValueType.STRING,
                description = "PDF only: `text` (default) extracts paginated plain text; `images` renders pages as images that travel with this tool round (requires vision model)",
                stringValue = @StringValue(enums = {"text", "images"})))
        }),
    concurrentPolicy = ConcurrentPolicy.CONCURRENT,
    hasSideEffects = false,
    maxOutput = 8_000,
    timeout = 30_000L)
public class ReadDocumentToolExecutor implements PathFileToolExecutor {

    /** 与注解上的 {@code maxOutput} 一致的单次输出 token 上限。 */
    private static final int MAX_OUTPUT_TOKENS = 8_000;
    /**
     * POI/PDFBox 流式提取的快速字符上限。
     *
     * <p>先按 8000 码点快速早停，再用生产同源 {@link Tokenizer} 复核完整回执（含头尾提示）；
     * 若极端生僻字/Emoji 密集导致实际 token 超过 {@code maxOutput}，则按实测密度等比收紧
     * {@code maxChars} 重抽窗口，确保行号/页码坐标精确且尾部 {@code [Note: ...]} 绝不被框架 HEAD 截断。</p>
     */
    private static final int MAX_EXTRACT_CHARS = 8_000;
    /** token 预算回缩重抽的最大尝试次数（正常密度 1 次即过，极端密度通常 1~2 次收敛）。 */
    private static final int MAX_BUDGET_SHRINK_ATTEMPTS = 4;
    /** Excel 截断提示中最多列出的工作表名称数。 */
    private static final int MAX_LISTED_SHEETS = 20;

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
    private Tokenizer tokenizer = new DefaultTokenizer(new OpenAiTokenizer());

    public ReadDocumentToolExecutor(DocumentExtractorRegistry extractorRegistry,
                                    PdfDocumentReader pdfReader,
                                    SessionAttachmentStore sessionAttachments) {
        this.extractorRegistry = extractorRegistry;
        this.pdfReader = pdfReader;
        this.sessionAttachments = sessionAttachments;
    }

    /** 生产环境优先复用容器装配的 {@link Tokenizer}；未装配时使用默认 {@code o200k_base} 估算器。 */
    @Autowired(required = false)
    void setTokenizer(@Nullable Tokenizer tokenizer) {
        if (tokenizer != null) {
            this.tokenizer = tokenizer;
        }
    }

    /**
     * 只读打开文件。
     *
     * <p>必须与 {@link com.summit.lx.workflow.infrastructure.tools.file.read.ReadFileToolExecutor} 同判据：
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
                return ToolExecuteResult.err("Failed to read document: provide either path or attachmentId");
            }
            String pathArg = trimToNull(request.getPath());
            String attachmentId = trimToNull(request.getAttachmentId());
            if (pathArg == null && attachmentId == null) {
                return ToolExecuteResult.err("Failed to read document: provide either path or attachmentId");
            }
            if (pathArg != null && attachmentId != null) {
                return ToolExecuteResult.err("Failed to read document: path and attachmentId cannot both be specified; provide only one");
            }

            Map<String, Object> attributes = toolExecution.getAttributes() == null
                    ? Map.of() : toolExecution.getAttributes();
            ResolvedTarget target = attachmentId != null
                    ? resolveAttachment(attributes, attachmentId)
                    : resolveWorkspacePath(toolExecution.getWorkspace(), attributes, pathArg);

            Integer requestedStartLine = request.getStartLine();
            if (requestedStartLine != null && requestedStartLine < 1) {
                return ToolExecuteResult.err("Failed to read document: startLine must be at least 1");
            }
            String requestedSheet = trimToNull(request.getSheet());
            String lowerExt = target.extension().toLowerCase(Locale.ROOT);
            boolean isPdf = UploadRules.isPdfExtension(lowerExt);
            boolean isPptx = "pptx".equals(lowerExt);
            boolean isXlsx = "xlsx".equals(lowerExt);

            if (requestedSheet != null && !isXlsx) {
                return ToolExecuteResult.err("Failed to read document: sheet is only supported for .xlsx documents");
            }
            if ((request.getStartPage() != null || request.getEndPage() != null) && !isPdf && !isPptx) {
                return ToolExecuteResult.err("Failed to read document: startPage/endPage are only supported for PDF and PPTX documents; use startLine for other formats");
            }

            int tokenLimit = resolveTokenLimit(toolExecution);
            if (isPdf) {
                PdfReadMode mode = PdfReadMode.parse(request.getMode());
                if (mode == null) {
                    return ToolExecuteResult.err("Failed to read PDF: unsupported mode \"" + trimToNull(request.getMode())
                            + "\"; only text or images are supported");
                }
                if (mode == PdfReadMode.IMAGES && requestedStartLine != null) {
                    return ToolExecuteResult.err("Failed to read PDF images: startLine is only supported with mode=\"text\"");
                }
                return readPdf(target, mode, request, attributes, tokenLimit);
            }
            if (PdfReadMode.parse(request.getMode()) == PdfReadMode.IMAGES) {
                return ToolExecuteResult.err("Failed to read document: mode=\"images\" is only supported for PDF documents");
            }
            if (!extractorRegistry.supports(lowerExt)) {
                return ToolExecuteResult.err("Failed to read document: unsupported document format"
                        + (target.extension().isEmpty() ? "" : ": ." + target.extension()));
            }
            return readStructuredOrTextDocument(target, request, requestedSheet, tokenLimit);
        } catch (RejectedRead rejected) {
            return ToolExecuteResult.err(rejected.getMessage());
        } catch (OutWorkSpaceException outsideWorkspace) {
            return ToolExecuteResult.err("Document reading is restricted to the workspace; switch to Full Access mode to read documents outside the project");
        } catch (InvalidPathException invalidPath) {
            return ToolExecuteResult.err("Failed to read document: invalid document path format");
        } catch (Exception failure) {
            return ToolExecuteResult.err("Failed to read document: " + failure.getMessage());
        }
    }

    private ResolvedTarget resolveAttachment(Map<String, Object> attributes, String attachmentId) throws Exception {
        Long sessionId = ExecutionAttributes.readLong(attributes, ExecutionAttributes.SESSION_ID);
        if (sessionId == null) {
            throw new RejectedRead("Failed to read document: session ID is missing; cannot locate session attachment");
        }
        AttachmentFile located = sessionAttachments.locate(sessionId, attachmentId)
                .orElseThrow(() -> new RejectedRead("Failed to read document: session attachment does not exist or has expired: " + attachmentId));
        Path file = located.path();
        if (!Files.isRegularFile(file)) {
            throw new RejectedRead("Failed to read document: session attachment does not exist or is unreadable: " + located.meta().name());
        }
        UploadRules.ensureDocumentSize(Files.size(file));
        String ext = located.meta().extension();
        log.info("读取会话附件文档: sessionId={}, attachmentId={}, name={}", sessionId, attachmentId, located.meta().name());
        return new ResolvedTarget(file, ext, located.meta().name(), attachmentId);
    }

    private ResolvedTarget resolveWorkspacePath(@Nullable Workspace workspace,
                                                Map<String, Object> attributes,
                                                String displayPath) throws Exception {
        if (workspace == null) {
            throw new RejectedRead("Failed to read document: no workspace is available for this execution");
        }
        Path target = AgentPermissionMode.from(attributes).allowsOutsideWorkspace()
                ? workspace.resolve(displayPath)
                : workspace.resolveInside(displayPath);
        log.info("读取工作区文档: path={}", target);
        if (!Files.isRegularFile(target)) {
            throw new RejectedRead("Failed to read document: document does not exist or is not a readable file: " + displayPath);
        }
        UploadRules.ensureDocumentSize(Files.size(target));
        String ext = UploadRules.extractExtension(target.getFileName().toString());
        UploadRules.rejectIfLegacyOffice(ext);
        return new ResolvedTarget(target, ext, displayPath, null);
    }

    private ToolExecuteResult readStructuredOrTextDocument(ResolvedTarget target,
                                                           ReadDocumentRequest request,
                                                           @Nullable String requestedSheet,
                                                           int tokenLimit) {
        String lowerExt = target.extension().toLowerCase(Locale.ROOT);
        boolean isPptx = "pptx".equals(lowerExt);
        boolean isXlsx = "xlsx".equals(lowerExt);
        int requestedStartPage = (isPptx && request.getStartPage() != null) ? request.getStartPage() : 1;
        int startLine = request.getStartLine() == null ? 1 : request.getStartLine();
        return renderWithinTokenBudget(tokenLimit, charBudget -> {
            DocumentWindowRequest window = DocumentWindowRequest.builder()
                    .maxChars(charBudget)
                    .startLine(startLine)
                    .startPage(isPptx ? request.getStartPage() : null)
                    .endPage(isPptx ? request.getEndPage() : null)
                    .sheet(isXlsx ? requestedSheet : null)
                    .build();
            DocumentExtractResult result = extractorRegistry.extractWindow(target.file(), target.extension(), window);
            if (result.getText().isBlank() && !result.isTruncated()) {
                return "Document contains no extractable text content";
            }

            DocumentExtractResult.SlideRange slideRange = result.getSlideRange();
            boolean pptPartialRange = isPptx && slideRange != null
                    && (request.getStartPage() != null
                        || request.getEndPage() != null
                        || slideRange.endSlide() < slideRange.totalSlides());
            if (!result.isTruncated() && startLine == 1 && !pptPartialRange && requestedSheet == null) {
                return result.getText();
            }

            StructuredReadContext ctx = StructuredReadContext.builder()
                    .target(target)
                    .result(result)
                    .requestedStartPage(requestedStartPage)
                    .requestedStartLine(startLine)
                    .requestedSheet(requestedSheet)
                    .isPptx(isPptx)
                    .isXlsx(isXlsx)
                    .build();
            StringBuilder sb = new StringBuilder();
            sb.append(formatStructuredHeader(ctx));
            if (!result.getText().isBlank()) {
                sb.append("\n\n").append(result.getText());
            }
            appendStructuredNotes(sb, ctx);
            return sb.toString();
        });
    }

    private static String formatStructuredHeader(StructuredReadContext ctx) {
        StringBuilder header = new StringBuilder();
        header.append("\"").append(ctx.target().displayName()).append("\"");
        DocumentExtractResult.SlideRange slideRange = ctx.result().getSlideRange();
        if (ctx.isPptx() && slideRange != null && slideRange.endSlide() >= slideRange.startSlide()) {
            header.append(" slides ").append(slideRange.startSlide()).append("-").append(slideRange.endSlide())
                    .append(" (total ").append(slideRange.totalSlides()).append(" slides),");
        } else if (ctx.requestedSheet() != null) {
            header.append(" (sheet \"").append(ctx.requestedSheet()).append("\")");
        }
        header.append(" lines ").append(ctx.result().getStartLine()).append("-").append(ctx.result().getEndLine());
        return header.toString();
    }

    private static void appendStructuredNotes(StringBuilder sb, StructuredReadContext ctx) {
        ResolvedTarget target = ctx.target();
        DocumentExtractResult result = ctx.result();
        String sourceArg = target.sourceArg();
        if (ctx.isPptx() && result.getSlideRange() != null) {
            DocumentExtractResult.SlideRange slideRange = result.getSlideRange();
            if (result.isTruncated() && slideRange.lastSlideIncomplete()) {
                sb.append("\n\n[Note: Output reached the single-call character limit inside slide ")
                        .append(slideRange.endSlide()).append(".");
                if (result.isSingleLineTruncated()) {
                    appendSingleLineTruncatedNote(sb, result.getEndLine());
                }
                if (slideRange.endSlide() > ctx.requestedStartPage()) {
                    sb.append(" Call read_document with ").append(sourceArg)
                            .append(", startPage=").append(slideRange.endSlide())
                            .append(" to re-read slide ").append(slideRange.endSlide())
                            .append(" cleanly, or pass startPage=").append(ctx.requestedStartPage())
                            .append(", startLine=").append(result.getEndLine() + 1)
                            .append(" to continue from the next line]");
                } else {
                    sb.append(" Call read_document with ").append(sourceArg)
                            .append(", startPage=").append(slideRange.endSlide())
                            .append(", endPage=").append(slideRange.endSlide())
                            .append(", startLine=").append(result.getEndLine() + 1)
                            .append(" to continue reading this slide]");
                }
                if (slideRange.endSlide() < slideRange.totalSlides()) {
                    sb.append("\n[Note: Slides ").append(slideRange.endSlide() + 1)
                            .append("-").append(slideRange.totalSlides())
                            .append(" remain and can be read in subsequent calls]");
                }
                return;
            }
            if (result.isTruncated()) {
                sb.append("\n\n[Note: Slides ").append(slideRange.startSlide()).append("-")
                        .append(slideRange.endSlide())
                        .append(" are complete; output reached the single-call character limit. Call read_document with ")
                        .append(sourceArg).append(", startPage=").append(slideRange.endSlide() + 1)
                        .append(" to continue reading remaining slides ").append(slideRange.endSlide() + 1)
                        .append("-").append(slideRange.totalSlides()).append("]");
                return;
            }
            if (slideRange.endSlide() < slideRange.totalSlides()) {
                sb.append("\n\n[Note: Slides ").append(slideRange.endSlide() + 1)
                        .append("-").append(slideRange.totalSlides())
                        .append(" remain; call read_document with ").append(sourceArg)
                        .append(", startPage=").append(slideRange.endSlide() + 1).append(" to continue]");
            }
            return;
        }

        if (!result.isTruncated()) {
            return;
        }

        sb.append("\n\n[Note: Output reached the single-call character limit at line ")
                .append(result.getEndLine()).append(".");
        if (result.isSingleLineTruncated()) {
            appendSingleLineTruncatedNote(sb, result.getEndLine());
        }
        sb.append(" Call read_document with ").append(sourceArg);
        if (ctx.isXlsx() && ctx.requestedSheet() != null) {
            sb.append(", sheet=\"").append(ctx.requestedSheet()).append("\"");
        }
        sb.append(", startLine=").append(result.getEndLine() + 1).append(" to continue");
        if (!ctx.isXlsx() && target.attachmentId() == null && UploadRules.textExtensions().contains(target.extension().toLowerCase(Locale.ROOT))) {
            sb.append(" (for workspace text files, read_file supports a larger per-call budget)");
        }
        sb.append("]");

        if (ctx.isXlsx() && result.getSheetSummary() != null && result.getSheetSummary().totalSheetCount() > 1) {
            sb.append("\n[Note: Available sheets: ").append(formatSheetList(result.getSheetSummary()))
                    .append(". Pass sheet=\"<name>\" to read a specific worksheet directly]");
        }
    }

    private static void appendSingleLineTruncatedNote(StringBuilder sb, int lineNumber) {
        sb.append(" Line ").append(lineNumber)
                .append(" itself exceeded the single-call budget; the remainder of line ")
                .append(lineNumber)
                .append(" was truncated and cannot be continued with startLine.");
    }

    private static String formatSheetList(DocumentExtractResult.SheetSummary summary) {
        List<String> names = summary.sheetNames();
        int showCount = Math.min(names.size(), MAX_LISTED_SHEETS);
        String joined = String.join(", ", names.subList(0, showCount));
        int hidden = summary.totalSheetCount() - showCount;
        return hidden > 0 ? joined + " (+" + hidden + " more)" : joined;
    }

    private ToolExecuteResult readPdf(ResolvedTarget target,
                                      PdfReadMode mode,
                                      ReadDocumentRequest request,
                                      Map<String, Object> attributes,
                                      int tokenLimit) {
        int startPage = request.getStartPage() == null ? 1 : request.getStartPage();
        int startLine = request.getStartLine() == null ? 1 : request.getStartLine();
        boolean supportsVision = Boolean.TRUE.equals(attributes.get(ExecutionAttributes.MODEL_VISION));
        if (mode == PdfReadMode.IMAGES) {
            return readPdfImages(target, startPage, request.getEndPage(), attributes);
        }
        PdfTextReadContext ctx = PdfTextReadContext.builder()
                .target(target)
                .startPage(startPage)
                .endPage(request.getEndPage())
                .startLine(startLine)
                .supportsVision(supportsVision)
                .tokenLimit(tokenLimit)
                .build();
        return readPdfText(ctx);
    }

    private ToolExecuteResult readPdfText(PdfTextReadContext ctx) {
        ResolvedTarget target = ctx.target();
        return renderWithinTokenBudget(ctx.tokenLimit(), charBudget -> {
            PdfDocumentReader.PdfTextResult result = pdfReader.readText(
                    target.file(), ctx.startPage(), ctx.endPage(), ctx.startLine(), charBudget);
            StringBuilder sb = new StringBuilder();
            sb.append("\"").append(target.displayName()).append("\" pages ")
                    .append(result.startPage()).append("-").append(result.endPage())
                    .append(" (total ").append(result.totalPages()).append(" pages)");
            if (!result.text().isBlank()) {
                sb.append("\n\n").append(result.text());
            }
            if (result.sparse()) {
                sb.append("\n\n[Note: Very little usable text was extracted from these pages, which may be scanned or chart-heavy; if the model supports vision, use mode=\"images\" to inspect pages visually]");
            }
            if (result.pageTruncated()) {
                PdfDocumentReader.PageLineSlice slice = result.truncatedPageSlice();
                sb.append("\n\n[Note: Output reached the single-call character limit inside page ")
                        .append(result.endPage()).append(" (showing lines ")
                        .append(slice.startLine()).append("-").append(slice.endLine()).append(").");
                if (slice.singleLineTruncated()) {
                    appendSingleLineTruncatedNote(sb, slice.endLine());
                }
                sb.append(" Call read_document with ").append(target.sourceArg())
                        .append(", startPage=").append(result.endPage())
                        .append(", endPage=").append(result.endPage())
                        .append(", startLine=").append(slice.endLine() + 1)
                        .append(" to continue reading this page");
                if (ctx.supportsVision()) {
                    sb.append(", or use mode=\"images\" to inspect this page visually");
                }
                sb.append("]");
                if (result.endPage() < result.totalPages()) {
                    sb.append("\n[Note: Pages ").append(result.endPage() + 1)
                            .append("-").append(result.totalPages()).append(" also remain]");
                }
            } else if (result.truncated()) {
                sb.append("\n\n[Note: Pages ").append(result.startPage()).append("-")
                        .append(result.endPage())
                        .append(" are complete; output reached the single-call character limit. Call read_document with ")
                        .append(target.sourceArg()).append(", startPage=").append(result.endPage() + 1)
                        .append(" to continue reading remaining pages ").append(result.endPage() + 1)
                        .append("-").append(result.totalPages()).append("]");
            } else if (result.endPage() < result.totalPages()) {
                sb.append("\n\n[Note: Pages ").append(result.endPage() + 1)
                        .append("-").append(result.totalPages()).append(" remain and can be read in subsequent calls]");
            }
            return sb.toString();
        });
    }

    private ToolExecuteResult renderWithinTokenBudget(int tokenLimit, IntFunction<String> renderer) {
        int charBudget = MAX_EXTRACT_CHARS;
        String formatted = "";
        for (int attempt = 0; attempt < MAX_BUDGET_SHRINK_ATTEMPTS; attempt++) {
            formatted = renderer.apply(charBudget);
            int actualTokens = tokenizer.countText(formatted);
            if (actualTokens <= tokenLimit) {
                return ToolExecuteResult.success(formatted);
            }
            int nextBudget = shrinkCharBudget(charBudget, actualTokens, tokenLimit);
            if (nextBudget >= charBudget) {
                break;
            }
            charBudget = nextBudget;
        }
        return ToolExecuteResult.success(formatted);
    }

    private static int shrinkCharBudget(int currentMaxChars, int actualTokens, int tokenLimit) {
        // 预留 10% 余量吸收结构头、续读提示与 BPE 边界波动。
        int targetTokens = Math.max(1, (int) (tokenLimit * 0.90));
        int scaled = (int) ((long) currentMaxChars * targetTokens / Math.max(1, actualTokens));
        return Math.max(1, Math.min(currentMaxChars - 1, scaled));
    }

    private static int resolveTokenLimit(ToolExecution toolExecution) {
        ToolDefinition<?> definition = toolExecution.getToolDefinition();
        return (definition == null || definition.maxOutput() <= 0)
                ? MAX_OUTPUT_TOKENS
                : definition.maxOutput();
    }

    private ToolExecuteResult readPdfImages(ResolvedTarget target,
                                            int startPage,
                                            @Nullable Integer endPage,
                                            Map<String, Object> attributes) {
        if (!Boolean.TRUE.equals(attributes.get(ExecutionAttributes.MODEL_VISION))) {
            return ToolExecuteResult.err("Failed to read PDF images: the current model does not support image input; use mode=\"text\" to extract text or switch to a vision-capable model");
        }
        Long sessionId = ExecutionAttributes.readLong(attributes, ExecutionAttributes.SESSION_ID);
        if (sessionId == null) {
            return ToolExecuteResult.err("Failed to read PDF images: session ID is missing; cannot cache page images");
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
        receipt.append("Rendered \"").append(target.displayName()).append("\" pages ")
                .append(rendered.startPage()).append("-").append(rendered.endPage())
                .append(" (total ").append(rendered.totalPages())
                .append(" pages) as images, attached with this result.");
        if (rendered.endPage() < rendered.totalPages()) {
            receipt.append("\n[Note: Pages ").append(rendered.endPage() + 1)
                    .append("-").append(rendered.totalPages()).append(" remain and can be read in subsequent calls]");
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

    @Builder
    private record PdfTextReadContext(ResolvedTarget target,
                                      int startPage,
                                      @Nullable Integer endPage,
                                      int startLine,
                                      boolean supportsVision,
                                      int tokenLimit) {
    }

    @Builder
    private record StructuredReadContext(ResolvedTarget target,
                                         DocumentExtractResult result,
                                         int requestedStartPage,
                                         int requestedStartLine,
                                         @Nullable String requestedSheet,
                                         boolean isPptx,
                                         boolean isXlsx) {
    }

    private record ResolvedTarget(Path file, String extension, String displayName, @Nullable String attachmentId) {
        private String sourceArg() {
            return attachmentId != null
                    ? "attachmentId=\"" + attachmentId + "\""
                    : "path=\"" + displayName + "\"";
        }
    }

    private static final class RejectedRead extends RuntimeException {
        private RejectedRead(String message) {
            super(message, null, false, false);
        }
    }
}
