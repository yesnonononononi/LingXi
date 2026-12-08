package com.summit.dp.session;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.dp.session.application.port.SessionAttachmentStore.AttachmentContent;
import com.summit.dp.session.application.port.SessionAttachmentStore.StoredAttachment;
import com.summit.dp.session.infrastructure.attachment.LocalSessionAttachmentStore;
import com.summit.dp.session.infrastructure.draft.LocalSessionDraftImageStore;
import com.summit.dp.shared.utils.UploadRules;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class LocalSessionAttachmentStoreTest {

    @TempDir
    Path tempDir;

    private LocalSessionAttachmentStore store() {
        return new LocalSessionAttachmentStore(tempDir.toString(), new ObjectMapper());
    }

    @Test
    void shouldStoreLocateReadListAndDeleteAttachments() {
        LocalSessionAttachmentStore attachmentStore = store();
        UploadRules.ResolvedAttachmentType type = UploadRules.requireSupportedDocument("C:\\secret\\需求说明.md", "");
        byte[] content = "# 需求\n正文".getBytes(StandardCharsets.UTF_8);

        StoredAttachment stored = attachmentStore.store(1001L, type, "C:\\secret\\需求说明.md", content);
        assertEquals(32, stored.id().length());
        assertEquals("需求说明.md", stored.name());
        assertEquals("md", stored.extension());
        assertEquals("text", stored.kind());

        AttachmentContent readBack = attachmentStore.readBytes(1001L, stored.id()).orElseThrow();
        assertArrayEquals(content, readBack.data());
        assertEquals("需求说明.md", readBack.meta().name());

        // 不同会话下绝不能读取到别会话的附件
        assertTrue(attachmentStore.locate(2002L, stored.id()).isEmpty());
        // 非法附件 id 一律空返回
        assertTrue(attachmentStore.locate(1001L, "../../etc/passwd").isEmpty());

        assertEquals(1, attachmentStore.listSessionIds(10).size());

        attachmentStore.delete(1001L, List.of(stored.id()));
        assertTrue(attachmentStore.locate(1001L, stored.id()).isEmpty());

        attachmentStore.deleteSession(1001L);
        assertTrue(attachmentStore.listSessionIds(10).isEmpty());
    }

    @Test
    void shouldCoexistSafelyWithDraftImageStoreDuringCleanup() {
        LocalSessionAttachmentStore attachmentStore = store();
        LocalSessionDraftImageStore draftImageStore = new LocalSessionDraftImageStore(tempDir.toString());

        UploadRules.ResolvedAttachmentType docType = UploadRules.requireSupportedDocument("spec.docx", "");
        StoredAttachment doc = attachmentStore.store(42L, docType, "spec.docx", new byte[]{1, 2, 3});
        draftImageStore.store(42L, "image/png", "shot.png", new byte[]{4, 5, 6});

        // 删草稿图片目录时，attachments/42/files 仍保留
        assertDoesNotThrow(() -> draftImageStore.deleteSession(42L));
        assertTrue(attachmentStore.locate(42L, doc.id()).isPresent());

        // 再删会话附件目录，42 会话目录全部收干净
        attachmentStore.deleteSession(42L);
        assertTrue(attachmentStore.locate(42L, doc.id()).isEmpty());
        assertFalse(Files.exists(tempDir.resolve("attachments").resolve("42")));
    }

    @Test
    void shouldStoreReadAndCopyImageAttachmentsAcrossSessions() {
        LocalSessionAttachmentStore attachmentStore = store();
        byte[] imageBytes = {1, 2, 3, 4, 5};
        StoredAttachment stored = attachmentStore.store(
                100L, UploadRules.requireSupportedImage("image/png"), "screenshot.png", imageBytes);

        assertEquals("image", stored.kind());
        assertEquals("image/png", stored.mime());
        assertEquals("png", stored.extension());
        AttachmentContent readBack = attachmentStore.readBytes(100L, stored.id()).orElseThrow();
        assertArrayEquals(imageBytes, readBack.data());

        attachmentStore.copyToSession(100L, 200L, List.of(stored.id()));
        AttachmentContent copied = attachmentStore.readBytes(200L, stored.id()).orElseThrow();
        assertArrayEquals(imageBytes, copied.data());
        assertEquals("screenshot.png", copied.meta().name());
    }
}
