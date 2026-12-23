package com.summit.lx.workflow.infrastructure.tools.file.read;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.runtime.workspace.Workspace;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.session.infrastructure.attachment.LocalSessionAttachmentStore;
import com.summit.lx.shared.utils.UploadRules;
import com.summit.lx.shared.model.AgentPermissionMode;
import com.summit.lx.workflow.infrastructure.document.*;
import com.summit.lx.workflow.infrastructure.tools.config.properties.PdfDocumentProperties;
import com.summit.lx.workflow.infrastructure.tools.image.ImageCacheDirectory;
import com.summit.lx.workflow.infrastructure.tools.image.ImageNormalizer;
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
