package com.summit.dp.workflow.infrastructure.document;

import com.summit.dp.shared.exception.ClientException;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTextBox;
import org.apache.poi.xssf.usermodel.XSSFRow;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.geom.Rectangle2D;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DocumentExtractorTest {

    @TempDir
    Path tempDir;

    private final DocumentExtractorRegistry registry = new DocumentExtractorRegistry(List.of(
            new DocxTextExtractor(),
            new PptxTextExtractor(),
            new XlsxTextExtractor(),
            new PlainTextExtractor()
    ));

    @Test
    void shouldExtractDocxParagraphsAndTablesInOrder() throws IOException {
        Path file = tempDir.resolve("sample.docx");
        try (XWPFDocument doc = new XWPFDocument();
             OutputStream out = Files.newOutputStream(file)) {
            XWPFParagraph p1 = doc.createParagraph();
            p1.createRun().setText("第一段需求说明");
            XWPFTable table = doc.createTable(2, 2);
            table.getRow(0).getCell(0).setText("字段");
            table.getRow(0).getCell(1).setText("说明");
            table.getRow(1).getCell(0).setText("status");
            table.getRow(1).getCell(1).setText("启用");
            XWPFParagraph p2 = doc.createParagraph();
            p2.createRun().setText("结尾段落");
            doc.write(out);
        }

        String text = registry.extract(file, "docx", 10_000);
        assertTrue(text.contains("第一段需求说明"));
        assertTrue(text.contains("字段 | 说明"));
        assertTrue(text.contains("status | 启用"));
        assertTrue(text.contains("结尾段落"));
        assertTrue(text.indexOf("第一段需求说明") < text.indexOf("字段 | 说明"));
        assertTrue(text.indexOf("字段 | 说明") < text.indexOf("结尾段落"));
    }

    @Test
    void shouldExtractPptxSlides() throws IOException {
        Path file = tempDir.resolve("deck.pptx");
        try (XMLSlideShow ppt = new XMLSlideShow();
             OutputStream out = Files.newOutputStream(file)) {
            XSLFSlide slide1 = ppt.createSlide();
            XSLFTextBox box1 = slide1.createTextBox();
            box1.setAnchor(new Rectangle2D.Double(20, 20, 300, 100));
            box1.setText("项目概览\n第二行要点");

            XSLFSlide slide2 = ppt.createSlide();
            XSLFTextBox box2 = slide2.createTextBox();
            box2.setAnchor(new Rectangle2D.Double(20, 20, 300, 100));
            box2.setText("里程碑计划");
            ppt.write(out);
        }

        String text = registry.extract(file, "pptx", 10_000);
        assertTrue(text.contains("--- Slide 1 ---"));
        assertTrue(text.contains("项目概览"));
        assertTrue(text.contains("第二行要点"));
        assertTrue(text.contains("--- Slide 2 ---"));
        assertTrue(text.contains("里程碑计划"));
    }

    @Test
    void shouldExtractXlsxViaSaxAndStopEarlyWhenExceedingMaxChars() throws IOException {
        Path file = tempDir.resolve("report.xlsx");
        try (XSSFWorkbook workbook = new XSSFWorkbook();
             OutputStream out = Files.newOutputStream(file)) {
            XSSFSheet sheet1 = workbook.createSheet("成本表");
            XSSFRow header = sheet1.createRow(0);
            header.createCell(0).setCellValue("科目");
            header.createCell(2).setCellValue("金额");
            for (int r = 1; r <= 20; r++) {
                XSSFRow row = sheet1.createRow(r);
                row.createCell(0).setCellValue("项目-" + r);
                row.createCell(2).setCellValue(r * 100);
            }
            XSSFSheet sheet2 = workbook.createSheet("汇总");
            sheet2.createRow(0).createCell(0).setCellValue("总计");
            workbook.write(out);
        }

        String full = registry.extract(file, "xlsx", 10_000);
        assertTrue(full.contains("--- Sheet: 成本表 ---"));
        assertTrue(full.contains("科目\t\t金额"));
        assertTrue(full.contains("项目-1\t\t100"));
        assertTrue(full.contains("--- Sheet: 汇总 ---"));

        assertThrows(ClientException.class, () -> registry.extract(file, "xlsx", 25));
    }

    @Test
    void shouldExtractUtf8TextAndRejectBinaryOrInvalidEncoding() throws IOException {
        Path md = tempDir.resolve("notes.md");
        Files.writeString(md, "\uFEFF# 标题\n正文内容", StandardCharsets.UTF_8);
        assertEquals("# 标题\n正文内容", registry.extract(md, "md", 10_000));

        Path fakeTxt = tempDir.resolve("fake.txt");
        Files.write(fakeTxt, new byte[]{'P', 'K', 0, 1, 2, 3});
        assertThrows(ClientException.class, () -> registry.extract(fakeTxt, "txt", 10_000));

        Path gbkTxt = tempDir.resolve("gbk.txt");
        Files.write(gbkTxt, new byte[]{(byte) 0xD6, (byte) 0xD0, (byte) 0xCE, (byte) 0xC4});
        assertThrows(ClientException.class, () -> registry.extract(gbkTxt, "txt", 10_000));
    }

    @Test
    void shouldRejectCorruptedOfficeAndLegacyFormats() throws IOException {
        Path brokenDocx = tempDir.resolve("broken.docx");
        Files.writeString(brokenDocx, "not a zip archive", StandardCharsets.UTF_8);
        assertThrows(ClientException.class, () -> registry.extract(brokenDocx, "docx", 10_000));

        Path legacy = tempDir.resolve("old.doc");
        Files.writeString(legacy, "dummy", StandardCharsets.UTF_8);
        ClientException err = assertThrows(ClientException.class, () -> registry.extract(legacy, "doc", 10_000));
        assertTrue(err.getMessage().contains(".docx"));
    }
}
