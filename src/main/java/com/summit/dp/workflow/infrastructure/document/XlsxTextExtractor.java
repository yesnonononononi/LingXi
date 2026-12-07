package com.summit.dp.workflow.infrastructure.document;

import com.summit.dp.shared.exception.ClientException;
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
