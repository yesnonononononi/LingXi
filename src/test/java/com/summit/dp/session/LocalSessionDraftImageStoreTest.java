package com.summit.dp.session;

import com.summit.dp.session.application.port.SessionDraftImageStore;
import com.summit.dp.session.application.port.SessionDraftImageStore.DraftImageContent;
import com.summit.dp.session.application.port.SessionDraftImageStore.DraftStoredImage;
import com.summit.dp.session.infrastructure.draft.LocalSessionDraftImageStore;
import com.summit.dp.shared.exception.ClientException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 草稿图片磁盘实现的真库用例：落盘、按标识读回、搬进队列、整目录删，以及路径白名单。
 *
 * <p>这些行为都「静默失败」才可怕：读不回来只是缩略图空着，路径校验漏了才是安全问题，
 * 所以每一条都断言真实文件系统结果。</p>
 */
class LocalSessionDraftImageStoreTest {

    private static final long SESSION = 20251122001L;
    private static final byte[] PNG = "png-bytes".getBytes(StandardCharsets.UTF_8);
    private static final byte[] JPG = "jpg-bytes".getBytes(StandardCharsets.UTF_8);

    @TempDir
    Path dataDir;

    private LocalSessionDraftImageStore store() {
        return new LocalSessionDraftImageStore(dataDir.toString());
    }

    @Test
    void storesReadsAndListsWithTheOriginalDisplayName() {
        LocalSessionDraftImageStore store = store();

        DraftStoredImage stored = store.store(SESSION, "image/png", "截图.png", PNG);

        assertEquals(32, stored.id().length(), "标识是 32 位十六进制 uuid");
        assertEquals("截图.png", stored.name());
        assertEquals("image/png", stored.mime());
        assertEquals(PNG.length, stored.size());

        DraftImageContent content = store.read(SESSION, stored.id()).orElseThrow();
        assertEquals("image/png", content.mime());
        assertArrayEquals(PNG, content.data());

        List<DraftStoredImage> listed = store.list(SESSION);
        assertEquals(1, listed.size());
        assertEquals(stored.id(), listed.getFirst().id());
    }

    @Test
    void mimeComesFromTheStoredExtensionNotFromTheCaller() {
        LocalSessionDraftImageStore store = store();
        DraftStoredImage stored = store.store(SESSION, "image/jpeg", "photo.jpg", JPG);

        // 读取方只有文件名可用：Content-Type 必须能按后缀还原，否则前端拿到的图会被当二进制。
        assertEquals("image/jpeg", store.read(SESSION, stored.id()).orElseThrow().mime());
        assertEquals("image/jpeg", store.find(SESSION, stored.id()).orElseThrow().mime());
    }

    @Test
    void moveToHandsTheFileOverAndLeavesTheDraftDirectoryEmpty() throws IOException {
        LocalSessionDraftImageStore store = store();
        DraftStoredImage stored = store.store(SESSION, "image/png", "a.png", PNG);
        Path queueDirectory = dataDir.resolve("pending-attachments").resolve(String.valueOf(SESSION));

        Path moved = store.moveTo(SESSION, stored.id(), queueDirectory).orElseThrow();

        assertTrue(Files.isRegularFile(moved));
        assertArrayEquals(PNG, Files.readAllBytes(moved));
        assertTrue(store.list(SESSION).isEmpty(), "搬走之后草稿目录里不该还留着这张图");
    }

    @Test
    void deleteSessionRemovesTheWholeDraftDirectory() {
        LocalSessionDraftImageStore store = store();
        store.store(SESSION, "image/png", "a.png", PNG);
        store.store(SESSION, "image/jpeg", "b.jpg", JPG);

        store.deleteSession(SESSION);

        assertTrue(store.list(SESSION).isEmpty());
        assertTrue(store.read(SESSION, "ffffffffffffffffffffffffffffffff").isEmpty());
        assertFalse(Files.exists(dataDir.resolve("attachments").resolve(String.valueOf(SESSION))));
    }

    @Test
    void rejectsUnknownFormatsAndForgedIdentifiers() {
        LocalSessionDraftImageStore store = store();
        DraftStoredImage stored = store.store(SESSION, "image/png", "a.png", PNG);

        assertEquals("暂不支持的图片格式: text/plain",
                assertThrows(ClientException.class,
                        () -> store.store(SESSION, "text/plain", "a.txt", PNG)).getMessage());

        // 标识直接参与文件名：非法形态一律当「不存在」，不能拼出一条能上跳的路径。
        assertTrue(store.read(SESSION, "../../drafts/1").isEmpty());
        assertTrue(store.read(SESSION, "FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFF").isEmpty());
        assertTrue(store.find(SESSION, stored.id()).isPresent());
        assertTrue(store.read(SESSION + 1, stored.id()).isEmpty(), "别的会话读不到这张图");
    }

    @Test
    void storeRejectsEmptyPayload() {
        LocalSessionDraftImageStore store = store();
        assertThrows(ClientException.class, () -> store.store(SESSION, "image/png", "a.png", new byte[0]));
        assertThrows(ClientException.class, () -> store.store(SESSION, "image/png", "a.png", null));
        assertTrue(store.list(SESSION).isEmpty());
    }

    @Test
    void missingFilesAndForeignFilesAreIgnoredWhenListing() throws IOException {
        LocalSessionDraftImageStore store = store();
        store.store(SESSION, "image/png", "a.png", PNG);
        Path directory = dataDir.resolve("attachments").resolve(String.valueOf(SESSION)).resolve("draft");
        // 别人放进来的文件不归清理管，也不该被算成一张草稿图。
        Files.writeString(directory.resolve("readme.txt"), "not an image");

        assertEquals(1, store.list(SESSION).size());
        assertTrue(store.read(SESSION, "0123456789abcdef0123456789abcdef").isEmpty());
        assertEquals(Optional.empty(), store.moveTo(SESSION, "0123456789abcdef0123456789abcdef", dataDir.resolve("tmp")));
    }
}
