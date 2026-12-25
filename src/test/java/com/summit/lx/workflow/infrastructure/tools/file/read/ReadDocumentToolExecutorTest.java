package com.summit.lx.workflow.infrastructure.tools.file.read;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.runtime.workspace.Workspace;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.harness.net.openai.OpenAiTokenizer;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.session.infrastructure.attachment.LocalSessionAttachmentStore;
import com.summit.lx.shared.utils.UploadRules;
import com.summit.lx.shared.model.AgentPermissionMode;
import com.summit.lx.workflow.infrastructure.document.*;
import com.summit.lx.workflow.infrastructure.tools.config.properties.PdfDocumentProperties;
import com.summit.lx.workflow.infrastructure.tools.image.ImageCacheDirectory;
import com.summit.lx.workflow.infrastructure.tools.image.ImageNormalizer;
import com.summit.runtime.conversation.DefaultTokenizer;
import com.summit.runtime.workspace.LocalWorkspace;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFTextBox;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.geom.Rectangle2D;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ReadDocumentToolExecutorTest {

    @TempDir
    Path tempDir;

    private final DocumentExtractorRegistry registry = new DocumentExtractorRegistry(List.of(
            new DocxTextExtractor(),
            new PptxTextExtractor(),
            new XlsxTextExtractor(),
            new PlainTextExtractor()
    ));

    private ReadDocumentToolExecutor executor() {
        return new ReadDocumentToolExecutor(
                registry,
                new PdfDocumentReader(new PdfDocumentProperties(), new ImageNormalizer(),
                        new ImageCacheDirectory(tempDir.toString())),
                new LocalSessionAttachmentStore(tempDir.toString(), new ObjectMapper()));
    }

    @Test
    void readsDocxPptxAndXlsxInsideWorkspace() throws IOException {
        Path wsRoot = Files.createDirectory(tempDir.resolve("ws"));
        try (XWPFDocument doc = new XWPFDocument();
             OutputStream out = Files.newOutputStream(wsRoot.resolve("spec.docx"))) {
            doc.createParagraph().createRun().setText("接口契约说明");
            doc.write(out);
        }
        try (XMLSlideShow ppt = new XMLSlideShow();
             OutputStream out = Files.newOutputStream(wsRoot.resolve("slides.pptx"))) {
            XSLFTextBox box = ppt.createSlide().createTextBox();
            box.setAnchor(new Rectangle2D.Double(10, 10, 200, 80));
            box.setText("架构汇报");
            ppt.write(out);
        }
        try (XSSFWorkbook wb = new XSSFWorkbook();
             OutputStream out = Files.newOutputStream(wsRoot.resolve("data.xlsx"))) {
            wb.createSheet("SheetA").createRow(0).createCell(0).setCellValue("指标值");
            wb.write(out);
        }

        Workspace workspace = new LocalWorkspace("ws", wsRoot.toString());
        ReadDocumentToolExecutor tool = executor();

        ToolExecuteResult docxRes = tool.execute(ToolExecution.builder()
                .workspace(workspace)
                .args("{\"path\":\"spec.docx\"}")
                .build());
        assertTrue(docxRes.isSuccess());
        assertTrue(docxRes.getToolOutput().contains("接口契约说明"));

        ToolExecuteResult pptxRes = tool.execute(ToolExecution.builder()
                .workspace(workspace)
                .args("{\"path\":\"slides.pptx\"}")
                .build());
        assertTrue(pptxRes.isSuccess());
        assertTrue(pptxRes.getToolOutput().contains("架构汇报"));

        ToolExecuteResult xlsxRes = tool.execute(ToolExecution.builder()
                .workspace(workspace)
                .args("{\"path\":\"data.xlsx\"}")
                .build());
        assertTrue(xlsxRes.isSuccess());
        assertTrue(xlsxRes.getToolOutput().contains("指标值"));
    }

    @Test
    void enforcesWorkspaceBoundaryAndAllowsFullAccess() throws IOException {
        Path wsRoot = Files.createDirectory(tempDir.resolve("ws2"));
        Path outside = Files.createDirectory(tempDir.resolve("outside"));
        Path outsideDoc = outside.resolve("secret.docx");
        try (XWPFDocument doc = new XWPFDocument();
             OutputStream out = Files.newOutputStream(outsideDoc)) {
            doc.createParagraph().createRun().setText("机密内容");
            doc.write(out);
        }

        Workspace workspace = new LocalWorkspace("ws2", wsRoot.toString());
        ReadDocumentToolExecutor tool = executor();
        String args = "{\"path\":\"" + outsideDoc.toString().replace("\\", "\\\\") + "\"}";

        ToolExecuteResult denied = tool.execute(ToolExecution.builder()
                .workspace(workspace)
                .attributes(Map.of(AgentPermissionMode.ATTRIBUTE_KEY, AgentPermissionMode.APPROVAL_REQUIRED.name()))
                .args(args)
                .build());
        assertFalse(denied.isSuccess());
        assertTrue(denied.getToolOutput().contains("restricted to the workspace"));

        ToolExecuteResult allowed = tool.execute(ToolExecution.builder()
                .workspace(workspace)
                .attributes(Map.of(AgentPermissionMode.ATTRIBUTE_KEY, AgentPermissionMode.FULL_ACCESS.name()))
                .args(args)
                .build());
        assertTrue(allowed.isSuccess());
        assertTrue(allowed.getToolOutput().contains("机密内容"));
    }

    @Test
    void rejectsLegacyOfficeMissingOrInvalidArgs() throws IOException {
        Path wsRoot = Files.createDirectory(tempDir.resolve("ws3"));
        Files.writeString(wsRoot.resolve("legacy.doc"), "old", StandardCharsets.UTF_8);
        Workspace workspace = new LocalWorkspace("ws3", wsRoot.toString());
        ReadDocumentToolExecutor tool = executor();

        ToolExecuteResult legacyRes = tool.execute(ToolExecution.builder()
                .workspace(workspace)
                .args("{\"path\":\"legacy.doc\"}")
                .build());
        assertFalse(legacyRes.isSuccess());
        assertTrue(legacyRes.getToolOutput().contains(".docx"));

        ToolExecuteResult missingRes = tool.execute(ToolExecution.builder()
                .workspace(workspace)
                .args("{\"path\":\"absent.docx\"}")
                .build());
        assertFalse(missingRes.isSuccess());

        ToolExecuteResult blankRes = tool.execute(ToolExecution.builder()
                .workspace(workspace)
                .args("{}")
                .build());
        assertFalse(blankRes.isSuccess());

        ToolExecuteResult bothRes = tool.execute(ToolExecution.builder()
                .workspace(workspace)
                .args("{\"path\":\"legacy.doc\",\"attachmentId\":\"0123456789abcdef0123456789abcdef\"}")
                .build());
        assertFalse(bothRes.isSuccess());
        assertTrue(bothRes.getToolOutput().contains("provide only one"));
    }

    @Test
    void readsPdfTextAndImagesFromWorkspaceOrSessionAttachment() throws IOException {
        Path wsRoot = Files.createDirectory(tempDir.resolve("ws-pdf"));
        byte[] pdfBytes = createPdfBytes(3);
        Files.write(wsRoot.resolve("guide.pdf"), pdfBytes);

        LocalSessionAttachmentStore attachments = new LocalSessionAttachmentStore(tempDir.toString(), new ObjectMapper());
        String attachmentId = attachments.store(88L,
                UploadRules.requireSupportedDocument("uploaded.pdf", "application/pdf"),
                "uploaded.pdf",
                pdfBytes).id();
        ReadDocumentToolExecutor tool = new ReadDocumentToolExecutor(
                registry,
                new PdfDocumentReader(new PdfDocumentProperties(), new ImageNormalizer(),
                        new ImageCacheDirectory(tempDir.toString())),
                attachments);

        ToolExecuteResult textRes = tool.execute(ToolExecution.builder()
                .workspace(new LocalWorkspace("ws-pdf", wsRoot.toString()))
                .args("{\"path\":\"guide.pdf\",\"startPage\":2,\"endPage\":3}")
                .build());
        assertTrue(textRes.isSuccess());
        assertTrue(textRes.getToolOutput().contains("pages 2-3"));
        assertTrue(textRes.getToolOutput().contains("PDF text page 2"));
        assertTrue(textRes.getToolOutput().contains("PDF text page 3"));

        // 无工作区纯会话也能通过 attachmentId 读 PDF。
        ToolExecuteResult attTextRes = tool.execute(ToolExecution.builder()
                .attributes(Map.of(ExecutionAttributes.SESSION_ID, "88"))
                .args("{\"attachmentId\":\"" + attachmentId + "\",\"startPage\":1,\"endPage\":1}")
                .build());
        assertTrue(attTextRes.isSuccess());
        assertTrue(attTextRes.getToolOutput().contains("PDF text page 1"));

        ToolExecuteResult noVisionRes = tool.execute(ToolExecution.builder()
                .attributes(Map.of(ExecutionAttributes.SESSION_ID, "88", ExecutionAttributes.MODEL_VISION, false))
                .args("{\"attachmentId\":\"" + attachmentId + "\",\"startPage\":1,\"endPage\":2,\"mode\":\"images\"}")
                .build());
        assertFalse(noVisionRes.isSuccess());
        assertTrue(noVisionRes.getToolOutput().contains("mode=\"text\""));

        ToolExecuteResult imgRes = tool.execute(ToolExecution.builder()
                .attributes(Map.of(ExecutionAttributes.SESSION_ID, "88", ExecutionAttributes.MODEL_VISION, true))
                .args("{\"attachmentId\":\"" + attachmentId + "\",\"startPage\":1,\"endPage\":2,\"mode\":\"images\"}")
                .build());
        assertTrue(imgRes.isSuccess());
        assertTrue(imgRes.getToolOutput().contains("as images"));
        assertNotNull(imgRes.getToolMetaData());
        Object images = imgRes.getToolMetaData().get("images");
        assertInstanceOf(List.class, images);
        assertEquals(2, ((List<?>) images).size());
        // 每页都得作为图片送出去，且图注能指回具体页码。
        assertEquals(2, imgRes.getImages().size());
        assertTrue(imgRes.getImages().get(0).caption().endsWith("第 1 页"), imgRes.getImages().get(0).caption());
        assertTrue(imgRes.getImages().get(1).caption().endsWith("第 2 页"), imgRes.getImages().get(1).caption());
        assertTrue(imgRes.getImages().getFirst().image().getMimeType().startsWith("image/"),
                imgRes.getImages().getFirst().image().getMimeType());
        assertFalse(imgRes.getImages().getFirst().image().getBase64Data().isBlank());
        // 非法 mode 必须显式报错，不能静默降级成 text 让调用方以为按图读过了。
        ToolExecuteResult illegalMode = tool.execute(ToolExecution.builder()
                .attributes(Map.of(ExecutionAttributes.SESSION_ID, "88", ExecutionAttributes.MODEL_VISION, true))
                .args("{\"attachmentId\":\"" + attachmentId + "\",\"startPage\":1,\"mode\":\"picture\"}")
                .build());
        assertFalse(illegalMode.isSuccess());
        assertTrue(illegalMode.getToolOutput().contains("only text or images are supported"));
    }

    @Test
    void degradesGracefullyForOversizedDocxXlsxPptxAndTextAttachment() throws IOException {
        Path wsRoot = Files.createDirectory(tempDir.resolve("ws-large"));
        String payload = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";

        // 1) 超长 DOCX：不再报错，而是返回部分内容 + startLine 续读提示，并可读完尾段。
        try (XWPFDocument doc = new XWPFDocument();
             OutputStream out = Files.newOutputStream(wsRoot.resolve("big.docx"))) {
            for (int i = 1; i <= 320; i++) {
                doc.createParagraph().createRun().setText("DOCX-" + i + "-" + payload);
            }
            doc.write(out);
        }

        // 2) 超长多 Sheet XLSX：截断提示附带工作表列表，支持 sheet 直达。
        try (XSSFWorkbook wb = new XSSFWorkbook();
             OutputStream out = Files.newOutputStream(wsRoot.resolve("big.xlsx"))) {
            var sheet1 = wb.createSheet("明细");
            for (int r = 0; r < 320; r++) {
                sheet1.createRow(r).createCell(0).setCellValue("ROW-" + r + "-" + payload);
            }
            wb.createSheet("结论").createRow(0).createCell(0).setCellValue("FINAL_SUMMARY_VALUE");
            wb.write(out);
        }

        // 3) 多页 PPTX：支持 startPage/endPage 范围读取与超限翻页提示。
        try (XMLSlideShow ppt = new XMLSlideShow();
             OutputStream out = Files.newOutputStream(wsRoot.resolve("deck.pptx"))) {
            for (int s = 1; s <= 3; s++) {
                XSLFTextBox box = ppt.createSlide().createTextBox();
                box.setAnchor(new Rectangle2D.Double(10, 10, 300, 100));
                box.setText("SLIDE_MARKER_" + s);
            }
            ppt.write(out);
        }

        // 4) 超长会话纯文本附件：返回 startLine 续读提示并可通过 attachmentId 续读完。
        StringBuilder largeTxt = new StringBuilder();
        for (int i = 1; i <= 320; i++) {
            largeTxt.append("TXT-").append(i).append("-").append(payload).append('\n');
        }
        LocalSessionAttachmentStore attachments = new LocalSessionAttachmentStore(tempDir.toString(), new ObjectMapper());
        String txtAttId = attachments.store(99L,
                UploadRules.requireSupportedDocument("notes.txt", "text/plain"),
                "notes.txt",
                largeTxt.toString().getBytes(StandardCharsets.UTF_8)).id();

        ReadDocumentToolExecutor tool = new ReadDocumentToolExecutor(
                registry,
                new PdfDocumentReader(new PdfDocumentProperties(), new ImageNormalizer(),
                        new ImageCacheDirectory(tempDir.toString())),
                attachments);
        Workspace workspace = new LocalWorkspace("ws-large", wsRoot.toString());

        ToolExecuteResult docxFirst = tool.execute(ToolExecution.builder()
                .workspace(workspace)
                .args("{\"path\":\"big.docx\"}")
                .build());
        assertTrue(docxFirst.isSuccess());
        assertTrue(docxFirst.getToolOutput().contains("startLine="));
        String docxCombined = readUntilContains(tool, ToolExecution.builder().workspace(workspace).build(),
                docxFirst.getToolOutput(), "{\"path\":\"big.docx\",\"startLine\":%d}", "DOCX-320-", 5);
        assertTrue(docxCombined.contains("DOCX-320-"));

        ToolExecuteResult xlsxFirst = tool.execute(ToolExecution.builder()
                .workspace(workspace)
                .args("{\"path\":\"big.xlsx\"}")
                .build());
        assertTrue(xlsxFirst.isSuccess());
        assertTrue(xlsxFirst.getToolOutput().contains("Available sheets: 明细, 结论"));
        ToolExecuteResult xlsxSheet = tool.execute(ToolExecution.builder()
                .workspace(workspace)
                .args("{\"path\":\"big.xlsx\",\"sheet\":\"结论\"}")
                .build());
        assertTrue(xlsxSheet.isSuccess());
        assertTrue(xlsxSheet.getToolOutput().contains("FINAL_SUMMARY_VALUE"));

        ToolExecuteResult pptxSlice = tool.execute(ToolExecution.builder()
                .workspace(workspace)
                .args("{\"path\":\"deck.pptx\",\"startPage\":2,\"endPage\":2}")
                .build());
        assertTrue(pptxSlice.isSuccess());
        assertTrue(pptxSlice.getToolOutput().contains("SLIDE_MARKER_2"));
        assertFalse(pptxSlice.getToolOutput().contains("SLIDE_MARKER_1"));
        assertTrue(pptxSlice.getToolOutput().contains("startPage=3"));

        ToolExecuteResult txtFirst = tool.execute(ToolExecution.builder()
                .attributes(Map.of(ExecutionAttributes.SESSION_ID, "99"))
                .args("{\"attachmentId\":\"" + txtAttId + "\"}")
                .build());
        assertTrue(txtFirst.isSuccess());
        assertTrue(txtFirst.getToolOutput().contains("attachmentId=\"" + txtAttId + "\""));
        String txtCombined = readUntilContains(tool,
                ToolExecution.builder().attributes(Map.of(ExecutionAttributes.SESSION_ID, "99")).build(),
                txtFirst.getToolOutput(),
                "{\"attachmentId\":\"" + txtAttId + "\",\"startLine\":%d}",
                "TXT-320-", 5);
        assertTrue(txtCombined.contains("TXT-320-"));
    }

    @Test
    void reportsExactContinuationHintsForPdfAndRejectsInvalidParameterCombinations() throws IOException {
        Path wsRoot = Files.createDirectory(tempDir.resolve("ws-hints"));
        // 构造单页超长 PDF（超过 8000 字符）验证页内 startLine 与 vision mode="images" 提示。
        Path densePdf = wsRoot.resolve("dense.pdf");
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            try (PDPageContentStream stream = new PDPageContentStream(doc, page)) {
                stream.beginText();
                stream.setFont(font, 4);
                stream.setLeading(3f);
                stream.newLineAtOffset(10, 820);
                for (int i = 1; i <= 220; i++) {
                    stream.showText("PDF_LINE_" + i + " " + "X".repeat(40));
                    stream.newLine();
                }
                stream.endText();
            }
            doc.save(densePdf.toFile());
        }
        Files.writeString(wsRoot.resolve("note.docx"), "placeholder", StandardCharsets.UTF_8);

        Workspace workspace = new LocalWorkspace("ws-hints", wsRoot.toString());
        ReadDocumentToolExecutor tool = executor();

        ToolExecuteResult first = tool.execute(ToolExecution.builder()
                .workspace(workspace)
                .attributes(Map.of(ExecutionAttributes.MODEL_VISION, true))
                .args("{\"path\":\"dense.pdf\",\"startPage\":1,\"endPage\":1}")
                .build());
        assertTrue(first.isSuccess());
        assertTrue(first.getToolOutput().contains("startLine="));
        assertTrue(first.getToolOutput().contains("mode=\"images\""));

        String pdfCombined = readUntilContains(tool, ToolExecution.builder().workspace(workspace).build(),
                first.getToolOutput(),
                "{\"path\":\"dense.pdf\",\"startPage\":1,\"endPage\":1,\"startLine\":%d}",
                "PDF_LINE_220", 5);
        assertTrue(pdfCombined.contains("PDF_LINE_220"));

        ToolExecuteResult badSheet = tool.execute(ToolExecution.builder()
                .workspace(workspace)
                .args("{\"path\":\"dense.pdf\",\"sheet\":\"S1\"}")
                .build());
        assertFalse(badSheet.isSuccess());
        assertFalse(badSheet.getToolOutput().isBlank());

        ToolExecuteResult badPageOnDocx = tool.execute(ToolExecution.builder()
                .workspace(workspace)
                .args("{\"path\":\"note.docx\",\"startPage\":2}")
                .build());
        assertFalse(badPageOnDocx.isSuccess());
        assertFalse(badPageOnDocx.getToolOutput().isBlank());

        ToolExecuteResult badLineOnImages = tool.execute(ToolExecution.builder()
                .workspace(workspace)
                .attributes(Map.of(ExecutionAttributes.MODEL_VISION, true))
                .args("{\"path\":\"dense.pdf\",\"mode\":\"images\",\"startLine\":2}")
                .build());
        assertFalse(badLineOnImages.isSuccess());
        assertFalse(badLineOnImages.getToolOutput().isBlank());

        ToolExecuteResult badStartLine = tool.execute(ToolExecution.builder()
                .workspace(workspace)
                .args("{\"path\":\"dense.pdf\",\"startLine\":0}")
                .build());
        assertFalse(badStartLine.isSuccess());
        assertFalse(badStartLine.getToolOutput().isBlank());
    }

    @Test
    void staysWithinOpenAiMaxOutputTokensForDenseRareCharsAndKeepsContinuationHint() throws IOException {
        Path wsRoot = Files.createDirectory(tempDir.resolve("ws-tokens"));
        String rareChars = "龘靐齾爩麤龗彁龖爨鬱鱺鸕蠿蠼靆鷾顟顠";
        StringBuilder sb = new StringBuilder();
        while (sb.codePointCount(0, sb.length()) < 9_000) {
            sb.append(rareChars).append('\n');
        }
        Files.writeString(wsRoot.resolve("rare.txt"), sb.toString(), StandardCharsets.UTF_8);

        ReadDocumentToolExecutor tool = executor();
        ToolExecuteResult res = tool.execute(ToolExecution.builder()
                .workspace(new LocalWorkspace("ws-tokens", wsRoot.toString()))
                .args("{\"path\":\"rare.txt\"}")
                .build());
        assertTrue(res.isSuccess());
        String output = res.getToolOutput();
        assertTrue(output.contains("[Note:"), "尾部续读提示不得被裁掉");
        assertTrue(output.endsWith("]"), "尾部续读提示必须完整闭合");

        DefaultTokenizer tokenizer = new DefaultTokenizer(new OpenAiTokenizer());
        int tokens = tokenizer.countText(output);
        assertTrue(tokens <= 8_000, "o200k_base 实测 token 不得超过 maxOutput=8000，实际=" + tokens);

        int nextLine = extractInt(output, "startLine=");
        ToolExecuteResult nextRes = tool.execute(ToolExecution.builder()
                .workspace(new LocalWorkspace("ws-tokens", wsRoot.toString()))
                .args("{\"path\":\"rare.txt\",\"startLine\":" + nextLine + "}")
                .build());
        assertTrue(nextRes.isSuccess());
        assertTrue(tokenizer.countText(nextRes.getToolOutput()) <= 8_000);
    }

    @Test
    void keepsOriginalStartPageInPptxContinuationHintAndReportsUncontinuableSingleLine() throws IOException {
        Path wsRoot = Files.createDirectory(tempDir.resolve("ws-pptx-base"));
        // 构造第 2 页较短、第 3 页较长（总计超过 8000 字符）的 PPTX，确保从 startPage=2 读会在第 3 页截断。
        try (XMLSlideShow ppt = new XMLSlideShow();
             OutputStream out = Files.newOutputStream(wsRoot.resolve("slides.pptx"))) {
            XSLFTextBox s1 = ppt.createSlide().createTextBox();
            s1.setAnchor(new Rectangle2D.Double(10, 10, 300, 80));
            s1.setText("SLIDE_ONE_IGNORED");

            XSLFTextBox s2 = ppt.createSlide().createTextBox();
            s2.setAnchor(new Rectangle2D.Double(10, 10, 300, 80));
            s2.setText("SLIDE_TWO_SHORT_MARKER");

            XSLFTextBox s3 = ppt.createSlide().createTextBox();
            s3.setAnchor(new Rectangle2D.Double(10, 10, 300, 400));
            StringBuilder s3Text = new StringBuilder();
            for (int i = 1; i <= 220; i++) {
                s3Text.append("S3_LINE_").append(i).append("_").append("A".repeat(40)).append('\n');
            }
            s3.setText(s3Text.toString());
            ppt.write(out);
        }

        // 单行超长文本（超过 8000 字符），验证提示诚实告知无法续读该行剩余字符。
        Files.writeString(wsRoot.resolve("single.txt"), "Z".repeat(9_000) + "\nSECOND_LINE_OK", StandardCharsets.UTF_8);

        Workspace workspace = new LocalWorkspace("ws-pptx-base", wsRoot.toString());
        ReadDocumentToolExecutor tool = executor();

        ToolExecuteResult first = tool.execute(ToolExecution.builder()
                .workspace(workspace)
                .args("{\"path\":\"slides.pptx\",\"startPage\":2}")
                .build());
        assertTrue(first.isSuccess());
        String firstOut = first.getToolOutput();
        assertTrue(firstOut.contains("startPage=3"));
        assertTrue(firstOut.contains("startPage=2, startLine="));

        // 方式 1：按提示携带 startPage=2 + startLine 续读，基准一致，必须能读到第 3 页尾段。
        String byLineCombined = readUntilContains(tool, ToolExecution.builder().workspace(workspace).build(),
                firstOut, "{\"path\":\"slides.pptx\",\"startPage\":2,\"startLine\":%d}", "S3_LINE_220_", 5);
        assertTrue(byLineCombined.contains("S3_LINE_220_"));
        assertFalse(byLineCombined.contains("SLIDE_ONE_IGNORED"));

        // 方式 2：按提示 startPage=3 从第 3 页第 1 行干净重读。
        ToolExecuteResult bySlide = tool.execute(ToolExecution.builder()
                .workspace(workspace)
                .args("{\"path\":\"slides.pptx\",\"startPage\":3}")
                .build());
        assertTrue(bySlide.isSuccess());
        assertTrue(bySlide.getToolOutput().contains("S3_LINE_1_"));
        assertFalse(bySlide.getToolOutput().contains("SLIDE_TWO_SHORT_MARKER"));

        ToolExecuteResult single = tool.execute(ToolExecution.builder()
                .workspace(workspace)
                .args("{\"path\":\"single.txt\"}")
                .build());
        assertTrue(single.isSuccess());
        assertTrue(single.getToolOutput().contains("cannot be continued"));
        int nextLine = extractInt(single.getToolOutput(), "startLine=");
        assertEquals(2, nextLine);
    }

    private static String readUntilContains(ReadDocumentToolExecutor tool,
                                            ToolExecution baseExecution,
                                            String initialOutput,
                                            String argsTemplate,
                                            String targetMarker,
                                            int maxFollowUps) {
        StringBuilder combined = new StringBuilder(initialOutput);
        String current = initialOutput;
        for (int i = 0; i < maxFollowUps && !combined.toString().contains(targetMarker); i++) {
            int nextLine = extractInt(current, "startLine=");
            ToolExecuteResult next = tool.execute(ToolExecution.builder()
                    .workspace(baseExecution.getWorkspace())
                    .attributes(baseExecution.getAttributes())
                    .args(String.format(argsTemplate, nextLine))
                    .build());
            assertTrue(next.isSuccess());
            current = next.getToolOutput();
            combined.append('\n').append(current);
        }
        return combined.toString();
    }

    private static int extractInt(String text, String marker) {
        int start = text.indexOf(marker);
        assertTrue(start >= 0, "未找到标记 " + marker + " in:\n" + text);
        int idx = start + marker.length();
        int end = idx;
        while (end < text.length() && Character.isDigit(text.charAt(end))) {
            end++;
        }
        return Integer.parseInt(text.substring(idx, end));
    }

    private static byte[] createPdfBytes(int pages) throws IOException {
        try (PDDocument doc = new PDDocument();
             java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
            PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            for (int i = 1; i <= pages; i++) {
                PDPage page = new PDPage(PDRectangle.A4);
                doc.addPage(page);
                try (PDPageContentStream stream = new PDPageContentStream(doc, page)) {
                    stream.beginText();
                    stream.setFont(font, 14);
                    stream.newLineAtOffset(72, 720);
                    stream.showText("PDF text page " + i + " detailed body content for testing.");
                    stream.endText();
                }
            }
            doc.save(out);
            return out.toByteArray();
        }
    }
}
