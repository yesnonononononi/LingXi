package com.summit.dp.workflow.infrastructure.tools.file.read;

import com.summit.core.runtime.workspace.Workspace;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import com.summit.dp.workflow.application.chat.ChatInputRules;
import com.summit.dp.workflow.infrastructure.document.*;
import com.summit.runtime.workspace.LocalWorkspace;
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
        return new ReadDocumentToolExecutor(registry, new ChatInputRules(200_000));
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
        assertTrue(denied.getToolOutput().contains("工作区内"));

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
    }
}
