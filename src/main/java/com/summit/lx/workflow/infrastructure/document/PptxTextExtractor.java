package com.summit.lx.workflow.infrastructure.document;

import com.summit.lx.shared.exception.ClientException;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFGroupShape;
import org.apache.poi.xslf.usermodel.XSLFNotes;
import org.apache.poi.xslf.usermodel.XSLFShape;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTable;
import org.apache.poi.xslf.usermodel.XSLFTableCell;
import org.apache.poi.xslf.usermodel.XSLFTableRow;
import org.apache.poi.xslf.usermodel.XSLFTextShape;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * PowerPoint（{@code .pptx}）纯文本提取器：按幻灯片顺序提取文本框、表格与演讲者备注。
 */
@Component
public class PptxTextExtractor implements DocumentTextExtractor {

    private static final Set<String> EXTENSIONS = Set.of("pptx");

    @Override
    public Set<String> supportedExtensions() {
        return EXTENSIONS;
    }

    @Override
    public String extract(Path file, int maxChars) {
        DocumentTextBuffer buffer = new DocumentTextBuffer(maxChars);
        try (InputStream in = Files.newInputStream(file);
             XMLSlideShow slideShow = new XMLSlideShow(in)) {
            List<XSLFSlide> slides = slideShow.getSlides();
            for (int i = 0; i < slides.size(); i++) {
                extractSlide(slides.get(i), i + 1, buffer);
            }
            return buffer.build();
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    @Override
    public DocumentExtractResult extractWindow(Path file, DocumentWindowRequest request) {
        int startLine = request.getStartLine();
        DocumentTextBuffer buffer = DocumentTextBuffer.window(startLine, request.getMaxChars());
        try (InputStream in = Files.newInputStream(file);
             XMLSlideShow slideShow = new XMLSlideShow(in)) {
            List<XSLFSlide> slides = slideShow.getSlides();
            int totalSlides = slides.size();
            if (totalSlides == 0) {
                if ((request.getStartPage() != null && request.getStartPage() > 1) || startLine > 1) {
                    throw new ClientException("PPTX 未包含任何幻灯片");
                }
                return DocumentExtractResult.builder().build();
            }

            int startSlide = request.getStartPage() == null ? 1 : request.getStartPage();
            if (startSlide < 1) {
                throw new ClientException("PPTX 起始幻灯片页码必须从 1 开始");
            }
            if (startSlide > totalSlides) {
                throw new ClientException("PPTX 共 " + totalSlides + " 页，起始页 " + startSlide + " 超出范围");
            }
            int requestedEnd = request.getEndPage() == null ? totalSlides : request.getEndPage();
            if (requestedEnd < startSlide) {
                throw new ClientException("PPTX 结束页（" + requestedEnd + "）不能小于起始页（" + startSlide + "）");
            }
            int actualEnd = Math.min(requestedEnd, totalSlides);

            int firstEmittedSlide = 0;
            int lastCompletedSlide = startSlide - 1;
            int coveredEnd = startSlide - 1;
            boolean lastSlideIncomplete = false;

            for (int slideNum = startSlide; slideNum <= actualEnd; slideNum++) {
                int includedBefore = buffer.includedLineCount();
                try {
                    extractSlide(slides.get(slideNum - 1), slideNum, buffer);
                    if (buffer.includedLineCount() > includedBefore && firstEmittedSlide == 0) {
                        firstEmittedSlide = slideNum;
                    }
                    lastCompletedSlide = slideNum;
                    coveredEnd = slideNum;
                } catch (DocumentTextBuffer.BudgetReachedException ignored) {
                    if (buffer.includedLineCount() > includedBefore) {
                        if (firstEmittedSlide == 0) {
                            firstEmittedSlide = slideNum;
                        }
                        coveredEnd = slideNum;
                        lastSlideIncomplete = true;
                    } else {
                        coveredEnd = lastCompletedSlide;
                        lastSlideIncomplete = false;
                    }
                    break;
                }
            }

            DocumentExtractResult base = buffer.toWindowResult(startLine);
            DocumentExtractResult.SlideRange slideRange = DocumentExtractResult.SlideRange.builder()
                    .startSlide(firstEmittedSlide > 0 ? firstEmittedSlide : startSlide)
                    .endSlide(coveredEnd)
                    .totalSlides(totalSlides)
                    .lastSlideIncomplete(lastSlideIncomplete)
                    .build();
            return DocumentExtractResult.builder()
                    .text(base.getText())
                    .startLine(base.getStartLine())
                    .endLine(base.getEndLine())
                    .truncated(base.isTruncated())
                    .singleLineTruncated(base.isSingleLineTruncated())
                    .slideRange(slideRange)
                    .build();
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private static void extractSlide(XSLFSlide slide, int slideNumber, DocumentTextBuffer buffer) {
        buffer.appendSectionHeader("--- Slide " + slideNumber + " ---");
        extractShapes(slide.getShapes(), buffer);
        appendNotes(slide.getNotes(), buffer);
    }

    private static void extractShapes(List<XSLFShape> shapes, DocumentTextBuffer buffer) {
        if (shapes == null) {
            return;
        }
        for (XSLFShape shape : shapes) {
            if (shape instanceof XSLFTextShape textShape) {
                appendMultilineText(textShape.getText(), buffer);
            } else if (shape instanceof XSLFTable table) {
                for (XSLFTableRow row : table.getRows()) {
                    String line = row.getCells().stream()
                            .map(PptxTextExtractor::cellText)
                            .collect(Collectors.joining(" | "));
                    buffer.appendLine(line);
                }
            } else if (shape instanceof XSLFGroupShape group) {
                extractShapes(group.getShapes(), buffer);
            }
        }
    }

    private static void appendNotes(XSLFNotes notes, DocumentTextBuffer buffer) {
        if (notes == null) {
            return;
        }
        for (XSLFShape shape : notes.getShapes()) {
            if (shape instanceof XSLFTextShape textShape) {
                String text = textShape.getText();
                if (text != null && !text.isBlank()) {
                    buffer.appendLine("[备注] " + text.trim());
                }
            }
        }
    }

    private static void appendMultilineText(String text, DocumentTextBuffer buffer) {
        if (text == null || text.isBlank()) {
            return;
        }
        for (String line : text.split("\\r?\\n")) {
            buffer.appendLine(line);
        }
    }

    private static String cellText(XSLFTableCell cell) {
        String raw = cell.getText();
        return raw == null ? "" : raw.replaceAll("\\s*\\r?\\n\\s*", " ").trim();
    }
}
