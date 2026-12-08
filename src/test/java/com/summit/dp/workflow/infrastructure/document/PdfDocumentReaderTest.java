package com.summit.dp.workflow.infrastructure.document;

import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.workflow.infrastructure.tools.config.properties.PdfDocumentProperties;
import com.summit.dp.workflow.infrastructure.tools.image.ImageCacheDirectory;
import com.summit.dp.workflow.infrastructure.tools.image.ImageNormalizer;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.Color;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;

class PdfDocumentReaderTest {

    @TempDir
    Path tempDir;

    private PdfDocumentReader reader(PdfDocumentProperties properties) {
        return new PdfDocumentReader(properties, new ImageNormalizer(), new ImageCacheDirectory(tempDir.toString()));
    }

    @Test
    void inspectsTotalPagesAndOutlineEntriesWithinConfiguredLimit() throws IOException {
        Path pdf = createTextPdf("outlined.pdf", 4, true);
        PdfDocumentProperties props = new PdfDocumentProperties();
        props.setOutlineMaxEntries(2);

        PdfDocumentReader.PdfMetadata metadata = reader(props).inspect(pdf);
        assertEquals(4, metadata.totalPages());
        assertEquals(2, metadata.outline().size());
        assertEquals("Chapter 1", metadata.outline().get(0).title());
        assertEquals(1, metadata.outline().get(0).page());
        assertEquals("Chapter 2", metadata.outline().get(1).title());
        assertEquals(2, metadata.outline().get(1).page());
    }

    @Test
    void readsPaginatedTextAndTruncatesOrFlagsSparsePages() throws IOException {
        Path pdf = createTextPdf("manual.pdf", 5, false);
        PdfDocumentProperties props = new PdfDocumentProperties();
        props.setMaxTextPages(2);
        PdfDocumentReader pdfReader = reader(props);

        PdfDocumentReader.PdfTextResult pageSlice = pdfReader.readText(pdf, 2, null, 9_000);
        assertEquals(5, pageSlice.totalPages());
        assertEquals(2, pageSlice.startPage());
        assertEquals(3, pageSlice.endPage());
        assertFalse(pageSlice.truncated());
        assertFalse(pageSlice.sparse());
        assertTrue(pageSlice.text().contains("Page 2 / 5"));
        assertTrue(pageSlice.text().contains("Alpha content on page 2"));
        assertTrue(pageSlice.text().contains("Alpha content on page 3"));

        ClientException tooManyPages = assertThrows(ClientException.class,
                () -> pdfReader.readText(pdf, 1, 4, 9_000));
        assertTrue(tooManyPages.getMessage().contains("2 页"));

        PdfDocumentReader.PdfTextResult truncated = pdfReader.readText(pdf, 1, 2, 40);
        assertTrue(truncated.truncated());

        Path blankPdf = createBlankPdf("scan.pdf");
        PdfDocumentReader.PdfTextResult sparse = pdfReader.readText(blankPdf, 1, 1, 9_000);
        assertTrue(sparse.sparse());
    }

    @Test
    void rendersPagesToImageCacheWithinConfiguredPageAndDpiBounds() throws IOException {
        Path pdf = createTextPdf("charts.pdf", 4, false);
        PdfDocumentProperties props = new PdfDocumentProperties();
        props.setMaxImagePages(2);
        props.setRenderDpi(120);
        PdfDocumentReader pdfReader = reader(props);

        PdfDocumentReader.PdfImageResult rendered = pdfReader.renderImages(pdf, 77L, "charts.pdf", 2, null);
        assertEquals(4, rendered.totalPages());
        assertEquals(2, rendered.startPage());
        assertEquals(3, rendered.endPage());
        assertEquals(2, rendered.pages().size());
        for (PdfDocumentReader.RenderedPage page : rendered.pages()) {
            assertEquals("jpg", page.ext());
            assertEquals("image/jpeg", page.mimeType());
            assertTrue(Math.max(page.width(), page.height()) <= ImageNormalizer.MAX_LONG_EDGE);
            assertNotNull(new ImageCacheDirectory(tempDir.toString()).resolve(77L, page.imageId(), page.ext()));
        }

        ClientException tooMany = assertThrows(ClientException.class,
                () -> pdfReader.renderImages(pdf, 77L, "charts.pdf", 1, 4));
        assertTrue(tooMany.getMessage().contains("2 页"));
    }

    @Test
    void rejectsEncryptedPdfAndInvalidPropertyValues() throws IOException {
        Path encrypted = tempDir.resolve("locked.pdf");
        try (PDDocument doc = new PDDocument()) {
            doc.addPage(new PDPage());
            StandardProtectionPolicy policy = new StandardProtectionPolicy("owner", "user", new AccessPermission());
            doc.protect(policy);
            doc.save(encrypted.toFile());
        }

        PdfDocumentReader pdfReader = reader(new PdfDocumentProperties());
        ClientException failure = assertThrows(ClientException.class, () -> pdfReader.inspect(encrypted));
        assertTrue(failure.getMessage().contains("加密"));

        PdfDocumentProperties props = new PdfDocumentProperties();
        assertThrows(ClientException.class, () -> props.setMaxTextPages(0));
        assertThrows(ClientException.class, () -> props.setMaxImagePages(0));
        assertThrows(ClientException.class, () -> props.setRenderDpi(50));
        assertThrows(ClientException.class, () -> props.setRenderDpi(400));
        assertThrows(ClientException.class, () -> props.setOutlineMaxEntries(-1));
        assertThrows(ClientException.class, () -> props.setTimeout(Duration.ZERO));
    }

    private Path createTextPdf(String filename, int pages, boolean withOutline) throws IOException {
        Path path = tempDir.resolve(filename);
        try (PDDocument doc = new PDDocument()) {
            PDDocumentOutline outline = withOutline ? new PDDocumentOutline() : null;
            if (outline != null) {
                doc.getDocumentCatalog().setDocumentOutline(outline);
            }
            PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            for (int i = 1; i <= pages; i++) {
                PDPage page = new PDPage(PDRectangle.A4);
                doc.addPage(page);
                try (PDPageContentStream stream = new PDPageContentStream(doc, page)) {
                    stream.beginText();
                    stream.setFont(font, 14);
                    stream.newLineAtOffset(72, 720);
                    stream.showText("Alpha content on page " + i + " with enough text for non sparse check.");
                    stream.endText();
                }
                if (outline != null) {
                    PDOutlineItem item = new PDOutlineItem();
                    item.setTitle("Chapter " + i);
                    item.setDestination(page);
                    outline.addLast(item);
                }
            }
            doc.save(path.toFile());
        }
        return path;
    }

    private Path createBlankPdf(String filename) throws IOException {
        Path path = tempDir.resolve(filename);
        Files.createDirectories(path.getParent());
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            try (PDPageContentStream stream = new PDPageContentStream(doc, page)) {
                stream.setNonStrokingColor(Color.BLUE);
                stream.addRect(50, 50, 200, 100);
                stream.fill();
            }
            doc.save(path.toFile());
        }
        return path;
    }
}
