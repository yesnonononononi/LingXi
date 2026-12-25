package com.summit.lx.workflow.infrastructure.document;

import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Word（{@code .docx}）纯文本提取器：按正文元素原有顺序提取段落与表格。
 */
@Component
public class DocxTextExtractor implements DocumentTextExtractor {

    private static final Set<String> EXTENSIONS = Set.of("docx");

    @Override
    public Set<String> supportedExtensions() {
        return EXTENSIONS;
    }

    @Override
    public String extract(Path file, int maxChars) {
        DocumentTextBuffer buffer = new DocumentTextBuffer(maxChars);
        extractInto(file, buffer);
        return buffer.build();
    }

    @Override
    public DocumentExtractResult extractWindow(Path file, DocumentWindowRequest request) {
        int startLine = request.getStartLine();
        DocumentTextBuffer buffer = DocumentTextBuffer.window(startLine, request.getMaxChars());
        try {
            extractInto(file, buffer);
        } catch (DocumentTextBuffer.BudgetReachedException ignored) {
            // 窗口模式达到字符预算时干净早停。
        }
        return buffer.toWindowResult(startLine);
    }

    private static void extractInto(Path file, DocumentTextBuffer buffer) {
        try (InputStream in = Files.newInputStream(file);
             XWPFDocument document = new XWPFDocument(in)) {
            for (IBodyElement element : document.getBodyElements()) {
                if (element instanceof XWPFParagraph paragraph) {
                    buffer.appendLine(paragraph.getText());
                } else if (element instanceof XWPFTable table) {
                    appendTable(table, buffer);
                }
            }
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private static void appendTable(XWPFTable table, DocumentTextBuffer buffer) {
        for (XWPFTableRow row : table.getRows()) {
            String rowText = row.getTableCells().stream()
                    .map(DocxTextExtractor::cellText)
                    .collect(Collectors.joining(" | "));
            buffer.appendLine(rowText);
        }
    }

    private static String cellText(XWPFTableCell cell) {
        String raw = cell.getText();
        return raw == null ? "" : raw.replaceAll("\\s*\\r?\\n\\s*", " ").trim();
    }
}
