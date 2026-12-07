package com.summit.dp.workflow.infrastructure.document;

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
                XSLFSlide slide = slides.get(i);
                buffer.appendSectionHeader("--- Slide " + (i + 1) + " ---");
                extractShapes(slide.getShapes(), buffer);
                appendNotes(slide.getNotes(), buffer);
            }
            return buffer.build();
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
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
