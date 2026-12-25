package com.summit.lx.workflow.infrastructure.document;

import com.summit.lx.shared.exception.ClientException;
import org.apache.poi.openxml4j.exceptions.OpenXML4JException;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.opc.PackageAccess;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.util.XMLHelper;
import org.apache.poi.xssf.eventusermodel.ReadOnlySharedStringsTable;
import org.apache.poi.xssf.eventusermodel.XSSFReader;
import org.apache.poi.xssf.eventusermodel.XSSFSheetXMLHandler;
import org.apache.poi.xssf.eventusermodel.XSSFSheetXMLHandler.SheetContentsHandler;
import org.apache.poi.xssf.model.StylesTable;
import org.apache.poi.xssf.usermodel.XSSFComment;
import org.springframework.stereotype.Component;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.XMLReader;

import javax.xml.parsers.ParserConfigurationException;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Excel（{@code .xlsx}）纯文本提取器。
 *
 * <p><b>必须走 SAX 事件流</b>（{@link XSSFReader} + {@link XSSFSheetXMLHandler}）：
 * {@code XSSFWorkbook} DOM 模式会把整张表全量建树进堆，遇到大表轻松吃掉几百 MB 内存；
 * SAX 流式按行吐出单元格，在 {@link DocumentTextBuffer} 触顶时可立刻中断解析。</p>
 */
@Component
public class XlsxTextExtractor implements DocumentTextExtractor {

    private static final Set<String> EXTENSIONS = Set.of("xlsx");
    /** 单行内跳跃列的最大制表符填充数，避免「只给 XFD 列设了格式」的空跨度刷满输出。 */
    private static final int MAX_COLUMN_GAP_TABS = 16;
    /** 摘要收集的工作表名称上限，避免极端多表工作簿撑大回执。 */
    private static final int MAX_COLLECTED_SHEET_NAMES = 100;

    @Override
    public Set<String> supportedExtensions() {
        return EXTENSIONS;
    }

    @Override
    public String extract(Path file, int maxChars) {
        DocumentTextBuffer buffer = new DocumentTextBuffer(maxChars);
        try (OPCPackage pkg = OPCPackage.open(file.toFile(), PackageAccess.READ)) {
            ReadOnlySharedStringsTable strings = new ReadOnlySharedStringsTable(pkg);
            XSSFReader reader = new XSSFReader(pkg);
            StylesTable styles = reader.getStylesTable();
            DataFormatter formatter = new DataFormatter(Locale.ROOT);
            XSSFReader.SheetIterator sheets = (XSSFReader.SheetIterator) reader.getSheetsData();
            while (sheets.hasNext()) {
                try (InputStream sheetStream = sheets.next()) {
                    buffer.appendSectionHeader("--- Sheet: " + sheets.getSheetName() + " ---");
                    parseSheet(styles, strings, formatter, sheetStream, buffer);
                }
            }
            return buffer.build();
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        } catch (OpenXML4JException | SAXException | ParserConfigurationException failure) {
            throw new ClientException("Excel 文档损坏或不受支持，无法解析");
        }
    }

    @Override
    public DocumentExtractResult extractWindow(Path file, DocumentWindowRequest request) {
        int startLine = request.getStartLine();
        String requestedSheet = normalizeSheetName(request.getSheet());
        DocumentTextBuffer buffer = DocumentTextBuffer.window(startLine, request.getMaxChars());
        List<String> sheetNames = new ArrayList<>();
        int totalSheetCount = 0;
        boolean matchedSheet = false;
        boolean budgetReached = false;

        try (OPCPackage pkg = OPCPackage.open(file.toFile(), PackageAccess.READ)) {
            ReadOnlySharedStringsTable strings = new ReadOnlySharedStringsTable(pkg);
            XSSFReader reader = new XSSFReader(pkg);
            StylesTable styles = reader.getStylesTable();
            DataFormatter formatter = new DataFormatter(Locale.ROOT);
            XSSFReader.SheetIterator sheets = (XSSFReader.SheetIterator) reader.getSheetsData();
            while (sheets.hasNext()) {
                if (Thread.currentThread().isInterrupted()) {
                    throw new ClientException("文档解析超时，请检查文件是否过大或已损坏");
                }
                try (InputStream sheetStream = sheets.next()) {
                    String sheetName = sheets.getSheetName();
                    totalSheetCount++;
                    if (sheetNames.size() < MAX_COLLECTED_SHEET_NAMES) {
                        sheetNames.add(sheetName);
                    }
                    if (budgetReached) {
                        continue;
                    }
                    if (requestedSheet != null && !sheetName.equals(requestedSheet)) {
                        continue;
                    }
                    matchedSheet = true;
                    try {
                        buffer.appendSectionHeader("--- Sheet: " + sheetName + " ---");
                        parseSheet(styles, strings, formatter, sheetStream, buffer);
                    } catch (DocumentTextBuffer.BudgetReachedException ignored) {
                        budgetReached = true;
                    }
                }
            }
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        } catch (OpenXML4JException | SAXException | ParserConfigurationException failure) {
            throw new ClientException("Excel 文档损坏或不受支持，无法解析");
        }

        if (requestedSheet != null && !matchedSheet) {
            throw new ClientException("Excel 中不存在名为 \"" + requestedSheet
                    + "\" 的工作表，可用工作表: " + String.join(", ", sheetNames));
        }

        DocumentExtractResult base = buffer.toWindowResult(startLine);
        return DocumentExtractResult.builder()
                .text(base.getText())
                .startLine(base.getStartLine())
                .endLine(base.getEndLine())
                .truncated(base.isTruncated())
                .singleLineTruncated(base.isSingleLineTruncated())
                .sheetSummary(new DocumentExtractResult.SheetSummary(sheetNames, totalSheetCount, requestedSheet))
                .build();
    }

    private static String normalizeSheetName(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static void parseSheet(StylesTable styles,
                                   ReadOnlySharedStringsTable strings,
                                   DataFormatter formatter,
                                   InputStream sheetStream,
                                   DocumentTextBuffer buffer)
            throws IOException, SAXException, ParserConfigurationException {
        XMLReader sheetParser = XMLHelper.newXMLReader();
        SheetRowCollector collector = new SheetRowCollector(buffer);
        XSSFSheetXMLHandler handler = new XSSFSheetXMLHandler(
                styles, null, strings, collector, formatter, false);
        sheetParser.setContentHandler(handler);
        sheetParser.parse(new InputSource(sheetStream));
    }

    private static final class SheetRowCollector implements SheetContentsHandler {

        private final DocumentTextBuffer buffer;
        private final StringBuilder rowBuilder = new StringBuilder();
        private int lastCol = -1;
        private boolean hasValue;

        private SheetRowCollector(DocumentTextBuffer buffer) {
            this.buffer = buffer;
        }

        @Override
        public void startRow(int rowNum) {
            rowBuilder.setLength(0);
            lastCol = -1;
            hasValue = false;
        }

        @Override
        public void endRow(int rowNum) {
            if (hasValue) {
                buffer.appendLine(rowBuilder.toString());
            }
        }

        @Override
        public void cell(String cellReference, String formattedValue, XSSFComment comment) {
            if (formattedValue == null || formattedValue.isBlank()) {
                return;
            }
            int col = cellReference == null ? lastCol + 1 : new CellReference(cellReference).getCol();
            if (hasValue && col > lastCol) {
                int gap = Math.min(col - lastCol, MAX_COLUMN_GAP_TABS);
                for (int i = 0; i < gap; i++) {
                    rowBuilder.append('\t');
                }
            }
            String cleaned = formattedValue.replaceAll("[\\r\\n]+", " ").trim();
            rowBuilder.append(cleaned);
            lastCol = col;
            hasValue = true;
        }
    }
}
