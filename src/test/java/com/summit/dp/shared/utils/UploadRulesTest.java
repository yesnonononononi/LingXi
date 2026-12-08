package com.summit.dp.shared.utils;

import com.summit.dp.session.domain.model.SessionMessage;
import com.summit.dp.shared.exception.ClientException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class UploadRulesTest {

    @Test
    void shouldAcceptSupportedImagesAndMapExtensions() {
        assertEquals("image/png", UploadRules.requireImageMime(" IMAGE/PNG "));
        assertEquals("png", UploadRules.requireSupportedImageFormat("image/png"));
        assertEquals("jpg", UploadRules.requireSupportedImageFormat("image/jpeg"));
        assertEquals("webp", UploadRules.requireSupportedImageFormat("image/webp"));
        assertEquals("gif", UploadRules.requireSupportedImageFormat("image/gif"));
        assertEquals("image/jpeg", UploadRules.imageMimeByExtension("JPG"));
        assertNull(UploadRules.imageMimeByExtension("bmp"));
        assertNull(UploadRules.imageExtension(null));
    }

    @Test
    void shouldRejectUnsupportedImageOrOverLimit() {
        assertThrows(ClientException.class, () -> UploadRules.requireImageMime("application/pdf"));
        assertThrows(ClientException.class, () -> UploadRules.requireSupportedImageFormat("image/bmp"));
        assertDoesNotThrow(() -> UploadRules.ensureImageCount(SessionMessage.MAX_IMAGE_COUNT));
        assertThrows(ClientException.class, () -> UploadRules.ensureImageCount(SessionMessage.MAX_IMAGE_COUNT + 1));
        assertThrows(ClientException.class, () -> UploadRules.ensureImageSize(0));
        assertDoesNotThrow(() -> UploadRules.ensureImageSize(UploadRules.IMAGE_MAX_BYTES));
        assertThrows(ClientException.class, () -> UploadRules.ensureImageSize(UploadRules.IMAGE_MAX_BYTES + 1));
    }

    @Test
    void shouldResolveOfficeAndTextDocumentsEvenWhenBrowserSendsOctetStream() {
        UploadRules.ResolvedAttachmentType docx = UploadRules.requireSupportedDocument(
                "需求评审.DOCX", "application/octet-stream");
        assertEquals(UploadRules.AttachmentKind.DOCUMENT, docx.kind());
        assertEquals("docx", docx.extension());
        assertTrue(docx.mime().contains("wordprocessingml"));

        UploadRules.ResolvedAttachmentType pptx = UploadRules.requireSupportedDocument("汇报.pptx", null);
        assertEquals(UploadRules.AttachmentKind.DOCUMENT, pptx.kind());
        assertEquals("pptx", pptx.extension());

        UploadRules.ResolvedAttachmentType xlsx = UploadRules.requireSupportedDocument("明细.xlsx", "");
        assertEquals(UploadRules.AttachmentKind.DOCUMENT, xlsx.kind());
        assertEquals("xlsx", xlsx.extension());

        UploadRules.ResolvedAttachmentType pdf = UploadRules.requireSupportedDocument("手册.PDF", "application/octet-stream");
        assertEquals(UploadRules.AttachmentKind.DOCUMENT, pdf.kind());
        assertEquals("pdf", pdf.extension());
        assertEquals(UploadRules.PDF_MIME, pdf.mime());

        UploadRules.ResolvedAttachmentType pdfByMime = UploadRules.requireSupportedDocument("unknown", "application/pdf");
        assertEquals(UploadRules.AttachmentKind.DOCUMENT, pdfByMime.kind());
        assertEquals("pdf", pdfByMime.extension());

        UploadRules.ResolvedAttachmentType md = UploadRules.requireSupportedDocument("README.md", "");
        assertEquals(UploadRules.AttachmentKind.TEXT, md.kind());
        assertEquals("md", md.extension());
        assertEquals("text/plain", md.mime());

        UploadRules.ResolvedAttachmentType dockerfile = UploadRules.requireSupportedDocument("Dockerfile", "");
        assertEquals(UploadRules.AttachmentKind.TEXT, dockerfile.kind());
        assertEquals("dockerfile", dockerfile.extension());
    }

    @Test
    void shouldRejectLegacyOfficeImagesAndUnknownExtensions() {
        ClientException legacyDoc = assertThrows(ClientException.class,
                () -> UploadRules.requireSupportedDocument("旧合同.doc", "application/msword"));
        assertTrue(legacyDoc.getMessage().contains(".docx"));

        assertThrows(ClientException.class,
                () -> UploadRules.requireSupportedDocument("old.ppt", null));
        assertThrows(ClientException.class,
                () -> UploadRules.requireSupportedDocument("old.xls", null));
        assertThrows(ClientException.class,
                () -> UploadRules.requireSupportedDocument("photo.png", "image/png"));
        assertThrows(ClientException.class,
                () -> UploadRules.requireSupportedDocument("archive.zip", "application/zip"));
        assertThrows(ClientException.class,
                () -> UploadRules.requireSupportedDocument("unknown", "application/octet-stream"));
    }

    @Test
    void shouldEnforceDocumentCountAndSizeBounds() {
        assertDoesNotThrow(() -> UploadRules.ensureDocumentCount(UploadRules.MAX_DOCUMENT_COUNT));
        assertThrows(ClientException.class, () -> UploadRules.ensureDocumentCount(UploadRules.MAX_DOCUMENT_COUNT + 1));

        assertThrows(ClientException.class, () -> UploadRules.ensureDocumentSize(0));
        assertDoesNotThrow(() -> UploadRules.ensureDocumentSize(UploadRules.DOCUMENT_MAX_BYTES));
        assertThrows(ClientException.class, () -> UploadRules.ensureDocumentSize(UploadRules.DOCUMENT_MAX_BYTES + 1));
    }

    @Test
    void shouldQueryMimeAndKindConsistently() {
        assertEquals("text/plain", UploadRules.documentMimeByExtension("java"));
        assertEquals(UploadRules.PDF_MIME, UploadRules.documentMimeByExtension("pdf"));
        assertEquals(UploadRules.AttachmentKind.DOCUMENT, UploadRules.documentKindByExtension("xlsx"));
        assertEquals(UploadRules.AttachmentKind.DOCUMENT, UploadRules.documentKindByExtension("pdf"));
        assertEquals(UploadRules.AttachmentKind.TEXT, UploadRules.documentKindByExtension("csv"));
        assertNull(UploadRules.documentKindByExtension("png"));
        assertTrue(UploadRules.isSupportedDocumentExtension("docx"));
        assertTrue(UploadRules.isSupportedDocumentExtension("pdf"));
        assertTrue(UploadRules.isPdfExtension("PDF"));
        assertFalse(UploadRules.isPdfExtension("docx"));
        assertFalse(UploadRules.isSupportedDocumentExtension("exe"));
    }
}
