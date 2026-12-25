package com.summit.lx.workflow.infrastructure.document;

import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.workflow.infrastructure.tools.config.properties.PdfDocumentProperties;
import com.summit.lx.workflow.infrastructure.tools.image.ImageCacheDirectory;
import com.summit.lx.workflow.infrastructure.tools.image.ImageNormalizer;
import lombok.extern.slf4j.Slf4j;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineNode;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 基于 PDFBox 的 PDF 分页读取与渲染器。
 *
 * <p>提供三种轻量操作：探查元信息（页数与书签目录）、按页提取纯文本、按页渲染并规整为会话缓存图片。
 * 所有操作均在虚拟线程内受 {@link PdfDocumentProperties#getTimeout()} 超时保护。</p>
 */
@Slf4j
@Component
public class PdfDocumentReader {

    /** 非空白有效字符数低于该阈值时，认为目标页大概率为扫描件或纯图片。 */
    private static final int SPARSE_TEXT_THRESHOLD = 20;
    /** 书签递归最大深度，防止畸形目录树造成深层递归。 */
    private static final int MAX_OUTLINE_DEPTH = 6;

    private final PdfDocumentProperties properties;
    private final ImageNormalizer imageNormalizer;
    private final @Nullable ImageCacheDirectory imageCache;

    /**
     * @param properties      PDF 分页与渲染参数
     * @param imageNormalizer 渲染页规整器
     * @param imageCache      会话图片缓存；只消费页数与书签、不做渲染的装配点可传 {@code null}
     */
    public PdfDocumentReader(PdfDocumentProperties properties,
                             ImageNormalizer imageNormalizer,
                             @Nullable ImageCacheDirectory imageCache) {
        this.properties = properties;
        this.imageNormalizer = imageNormalizer;
        this.imageCache = imageCache;
    }

    /** 书签目录条目（1 基页码，未能解析目标页时为 null）。 */
    public record OutlineEntry(int level, String title, @Nullable Integer page) {
    }

    /** PDF 轻量探查结果：总页数与裁剪后的目录。 */
    public record PdfMetadata(int totalPages, List<OutlineEntry> outline) {
        public PdfMetadata {
            outline = outline == null ? List.of() : List.copyOf(outline);
        }
    }

    /** 单页文本触及字符预算时的页内行切片信息（1 基行号）。 */
    public record PageLineSlice(int startLine, int endLine, boolean singleLineTruncated) {
    }

    /** PDF 文本分页提取结果。 */
    public record PdfTextResult(
            int totalPages,
            int startPage,
            int endPage,
            String text,
            boolean truncated,
            boolean sparse,
            @Nullable PageLineSlice truncatedPageSlice) {

        public PdfTextResult(int totalPages, int startPage, int endPage, String text,
                             boolean truncated, boolean sparse) {
            this(totalPages, startPage, endPage, text, truncated, sparse, null);
        }

        /** 是否为单页内截断（而非干净的页间早停）。 */
        public boolean pageTruncated() {
            return truncatedPageSlice != null;
        }
    }

    /** 单页渲染并写入缓存后的图片元数据；{@code data} 是同一份字节，供工具直接随回执带出去。 */
    public record RenderedPage(
            int page,
            String imageId,
            String ext,
            String mimeType,
            int width,
            int height,
            int bytes,
            String label,
            byte[] data) {
    }

    /** PDF 图片分页渲染结果。 */
    public record PdfImageResult(
            int totalPages,
            int startPage,
            int endPage,
            List<RenderedPage> pages) {
        public PdfImageResult {
            pages = pages == null ? List.of() : List.copyOf(pages);
        }
    }

    /**
     * 探查 PDF 页数与书签目录，用于用户消息轻量索引卡。
     *
     * @param file PDF 文件路径
     * @return 总页数与书签目录
     */
    public PdfMetadata inspect(Path file) {
        return runWithTimeout(file, () -> {
            try (PDDocument document = Loader.loadPDF(file.toFile())) {
                int totalPages = requireNonEmptyPages(document);
                List<OutlineEntry> outline = readOutline(document);
                return new PdfMetadata(totalPages, outline);
            }
        });
    }

    /**
     * 按页码范围提取纯文本，受单次最大页数与字符预算限制。
     *
     * @param file      PDF 文件路径
     * @param startPage 起始页（1 基）
     * @param endPage   结束页（闭区间，为空时按 {@code maxTextPages} 自动推导）
     * @param maxChars  最大输出码点数
     * @return 提取结果（含实际覆盖页码、截断与稀疏提示）
     */
    public PdfTextResult readText(Path file, int startPage, @Nullable Integer endPage, int maxChars) {
        return readText(file, startPage, endPage, 1, maxChars);
    }

    /**
     * 按页码范围与起始页的页内行号提取纯文本。
     *
     * <p>跨页触顶时优先在完整页边界早停；首目标页本身超出预算时按行切片并填写
     * {@link PdfTextResult#truncatedPageSlice()}，支持后续带 {@code startLine} 续读同一页。</p>
     *
     * @param file      PDF 文件路径
     * @param startPage 起始页（1 基）
     * @param endPage   结束页（闭区间，为空时按 {@code maxTextPages} 自动推导）
     * @param startLine 起始页内的 1 基起始行号
     * @param maxChars  最大输出码点数
     * @return 提取结果
     */
    public PdfTextResult readText(Path file, int startPage, @Nullable Integer endPage, int startLine, int maxChars) {
        int budget = Math.max(1, maxChars);
        if (startPage < 1) {
            throw new ClientException("PDF 起始页码必须从 1 开始");
        }
        if (startLine < 1) {
            throw new ClientException("PDF 起始行号必须从 1 开始");
        }
        return runWithTimeout(file, () -> {
            try (PDDocument document = Loader.loadPDF(file.toFile())) {
                int totalPages = requireNonEmptyPages(document);
                PageWindow window = resolveWindow(startPage, endPage, totalPages, properties.getMaxTextPages(), "文本");
                PDFTextStripper stripper = new PDFTextStripper();
                stripper.setSortByPosition(true);

                StringBuilder buffer = new StringBuilder();
                int usedCodePoints = 0;
                int actualEnd = window.start();
                boolean truncated = false;
                PageLineSlice truncatedPageSlice = null;
                int nonWhitespaceCount = 0;

                for (int page = window.start(); page <= window.end(); page++) {
                    checkInterrupted();
                    stripper.setStartPage(page);
                    stripper.setEndPage(page);
                    List<String> pageLines = normalizePageLines(stripper.getText(document));
                    int pageStartLine = (page == window.start()) ? startLine : 1;
                    if (pageStartLine > 1) {
                        if (pageLines.isEmpty()) {
                            throw new ClientException("PDF 第 " + page + " 页未包含可提取文本，起始行 "
                                    + pageStartLine + " 超出范围");
                        }
                        if (pageStartLine > pageLines.size()) {
                            throw new ClientException("PDF 第 " + page + " 页共 " + pageLines.size()
                                    + " 行，起始行 " + pageStartLine + " 超出范围");
                        }
                    } else {
                        for (String line : pageLines) {
                            nonWhitespaceCount += countNonWhitespace(line);
                        }
                    }

                    String header = pageStartLine > 1
                            ? "--- Page " + page + " / " + totalPages + " (from line " + pageStartLine + ") ---\n"
                            : "--- Page " + page + " / " + totalPages + " ---\n";
                    String pageBody = pageStartLine <= pageLines.size()
                            ? String.join("\n", pageLines.subList(pageStartLine - 1, pageLines.size()))
                            : "";
                    String section = (buffer.isEmpty() ? "" : "\n\n") + header + pageBody;
                    int sectionCodePoints = section.codePointCount(0, section.length());

                    if (usedCodePoints + sectionCodePoints <= budget) {
                        buffer.append(section);
                        usedCodePoints += sectionCodePoints;
                        actualEnd = page;
                        continue;
                    }

                    if (!buffer.isEmpty()) {
                        actualEnd = page - 1;
                        truncated = true;
                        break;
                    }

                    truncatedPageSlice = appendTruncatedSinglePage(buffer, header, pageLines, pageStartLine, budget);
                    actualEnd = page;
                    truncated = true;
                    break;
                }

                boolean sparse = (startLine == 1) && (nonWhitespaceCount < SPARSE_TEXT_THRESHOLD);
                return new PdfTextResult(
                        totalPages, window.start(), actualEnd, buffer.toString(), truncated, sparse, truncatedPageSlice);
            }
        });
    }

    private static PageLineSlice appendTruncatedSinglePage(StringBuilder buffer,
                                                           String header,
                                                           List<String> pageLines,
                                                           int pageStartLine,
                                                           int budget) {
        int headerCodePoints = header.codePointCount(0, header.length());
        if (budget <= headerCodePoints) {
            String firstLine = pageLines.isEmpty() ? "" : pageLines.get(pageStartLine - 1);
            buffer.append(truncateByCodePoints(header + firstLine, budget));
            return new PageLineSlice(pageStartLine, pageStartLine, true);
        }

        buffer.append(header);
        int remaining = budget - headerCodePoints;
        int endLine = pageStartLine;
        boolean appendedAnyLine = false;
        boolean singleLineTruncated = false;

        for (int line = pageStartLine; line <= pageLines.size(); line++) {
            String content = pageLines.get(line - 1);
            int prefixCodePoints = appendedAnyLine ? 1 : 0;
            int lineCodePoints = content.codePointCount(0, content.length());
            if (prefixCodePoints + lineCodePoints <= remaining) {
                if (appendedAnyLine) {
                    buffer.append('\n');
                }
                buffer.append(content);
                remaining -= prefixCodePoints + lineCodePoints;
                endLine = line;
                appendedAnyLine = true;
                continue;
            }
            if (!appendedAnyLine) {
                buffer.append(truncateByCodePoints(content, remaining));
                endLine = line;
                singleLineTruncated = true;
            }
            break;
        }
        return new PageLineSlice(pageStartLine, endLine, singleLineTruncated);
    }

    /**
     * 按页码范围渲染 PDF 页面为规整后的 JPEG 并写入会话图片缓存。
     *
     * @param file         PDF 文件路径
     * @param sessionId    会话 ID
     * @param displayLabel 用于图片注入提示的展示名
     * @param startPage    起始页（1 基）
     * @param endPage      结束页（闭区间，为空时按 {@code maxImagePages} 自动推导）
     * @return 渲染与缓存结果
     */
    public PdfImageResult renderImages(Path file, long sessionId, String displayLabel,
                                       int startPage, @Nullable Integer endPage) {
        if (imageCache == null) {
            throw new IllegalStateException("PDF 图片渲染缺少会话图片缓存依赖");
        }
        if (startPage < 1) {
            throw new ClientException("PDF 起始页码必须从 1 开始");
        }
        return runWithTimeout(file, () -> {
            try (PDDocument document = Loader.loadPDF(file.toFile())) {
                int totalPages = requireNonEmptyPages(document);
                PageWindow window = resolveWindow(startPage, endPage, totalPages, properties.getMaxImagePages(), "图片");
                PDFRenderer renderer = new PDFRenderer(document);
                List<RenderedPage> pages = new ArrayList<>(window.end() - window.start() + 1);
                String safeLabel = (displayLabel == null || displayLabel.isBlank()) ? "document.pdf" : displayLabel.trim();

                for (int page = window.start(); page <= window.end(); page++) {
                    checkInterrupted();
                    BufferedImage rendered = renderer.renderImageWithDPI(page - 1, properties.getRenderDpi(), ImageType.RGB);
                    ImageNormalizer.NormalizedImage normalized = imageNormalizer.normalize(rendered);
                    ImageCacheDirectory.CachedImage cached = imageCache.store(
                            sessionId, normalized.data(), normalized.extension());
                    pages.add(new RenderedPage(
                            page,
                            cached.imageId(),
                            normalized.extension(),
                            normalized.mimeType(),
                            normalized.width(),
                            normalized.height(),
                            normalized.data().length,
                            safeLabel + " 第 " + page + " 页",
                            normalized.data()));
                }
                return new PdfImageResult(totalPages, window.start(), window.end(), pages);
            }
        });
    }

    private record PageWindow(int start, int end) {
    }

    private static PageWindow resolveWindow(int startPage, @Nullable Integer endPage,
                                            int totalPages, int maxPagesPerCall, String modeLabel) {
        if (startPage > totalPages) {
            throw new ClientException("PDF 共 " + totalPages + " 页，起始页 " + startPage + " 超出范围");
        }
        int requestedEnd = endPage == null ? startPage + maxPagesPerCall - 1 : endPage;
        if (requestedEnd < startPage) {
            throw new ClientException("PDF 结束页（" + requestedEnd + "）不能小于起始页（" + startPage + "）");
        }
        int actualEnd = Math.min(requestedEnd, totalPages);
        int span = actualEnd - startPage + 1;
        if (span > maxPagesPerCall) {
            throw new ClientException("PDF " + modeLabel + "模式单次最多读取 " + maxPagesPerCall
                    + " 页（请求了第 " + startPage + "-" + actualEnd + " 页，共 " + span + " 页），请缩小页码范围");
        }
        return new PageWindow(startPage, actualEnd);
    }

    private static int requireNonEmptyPages(PDDocument document) {
        int totalPages = document.getNumberOfPages();
        if (totalPages <= 0) {
            throw new ClientException("PDF 未包含任何页面");
        }
        return totalPages;
    }

    private List<OutlineEntry> readOutline(PDDocument document) throws IOException {
        int limit = properties.getOutlineMaxEntries();
        if (limit <= 0) {
            return List.of();
        }
        PDDocumentOutline outline = document.getDocumentCatalog().getDocumentOutline();
        if (outline == null) {
            return List.of();
        }
        List<OutlineEntry> entries = new ArrayList<>();
        Set<PDOutlineItem> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        collectOutline(document, outline, 1, limit, visited, entries);
        return entries;
    }

    private void collectOutline(PDDocument document, PDOutlineNode node, int level, int limit,
                                Set<PDOutlineItem> visited, List<OutlineEntry> entries) {
        if (level > MAX_OUTLINE_DEPTH || entries.size() >= limit) {
            return;
        }
        PDOutlineItem current = node.getFirstChild();
        while (current != null && entries.size() < limit) {
            checkInterrupted();
            if (!visited.add(current)) {
                break;
            }
            String title = current.getTitle();
            if (title != null && !title.isBlank()) {
                Integer pageNum = resolveOutlinePage(document, current);
                entries.add(new OutlineEntry(level, title.trim(), pageNum));
            }
            collectOutline(document, current, level + 1, limit, visited, entries);
            current = current.getNextSibling();
        }
    }

    private static @Nullable Integer resolveOutlinePage(PDDocument document, PDOutlineItem item) {
        try {
            PDPage page = item.findDestinationPage(document);
            if (page == null) {
                return null;
            }
            int index = document.getPages().indexOf(page);
            return index >= 0 ? index + 1 : null;
        } catch (IOException | RuntimeException ignored) {
            return null;
        }
    }

    private <T> T runWithTimeout(Path file, Callable<T> task) {
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<T> future = executor.submit(task);
            try {
                return future.get(properties.getTimeout().toMillis(), TimeUnit.MILLISECONDS);
            } catch (TimeoutException timeout) {
                future.cancel(true);
                throw new ClientException("PDF 解析超时，请缩小页码范围或检查文件是否过大");
            } catch (InterruptedException interrupted) {
                future.cancel(true);
                Thread.currentThread().interrupt();
                throw new ClientException("PDF 解析被中断");
            } catch (ExecutionException execution) {
                throw translateFailure(file, execution.getCause());
            }
        }
    }

    private static ClientException translateFailure(Path file, Throwable cause) {
        if (cause instanceof ClientException client) {
            return client;
        }
        if (cause instanceof InvalidPasswordException) {
            return new ClientException("PDF 已加密，无法读取内容");
        }
        if (cause instanceof UncheckedIOException || cause instanceof IOException) {
            log.warn("读取或解析 PDF 失败: file={}", file.getFileName(), cause);
            return new ClientException("PDF 文件读取失败或格式已损坏");
        }
        log.warn("PDF 解析出现未预期异常: file={}", file.getFileName(), cause);
        return new ClientException("PDF 解析失败，请确认文件格式有效");
    }

    private static void checkInterrupted() {
        if (Thread.currentThread().isInterrupted()) {
            throw new ClientException("PDF 解析超时，请缩小页码范围或检查文件是否过大");
        }
    }

    private static List<String> normalizePageLines(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        String[] lines = raw.split("\\R");
        List<String> cleaned = new ArrayList<>(lines.length);
        for (String line : lines) {
            if (!line.isBlank()) {
                cleaned.add(line.stripTrailing());
            }
        }
        return cleaned;
    }

    private static int countNonWhitespace(String text) {
        int count = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            if (!Character.isWhitespace(cp)) {
                count++;
            }
            i += Character.charCount(cp);
        }
        return count;
    }

    private static String truncateByCodePoints(String text, int maxCodePoints) {
        if (text.codePointCount(0, text.length()) <= maxCodePoints) {
            return text;
        }
        int offset = text.offsetByCodePoints(0, maxCodePoints);
        return text.substring(0, offset);
    }
}
