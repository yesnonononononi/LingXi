package com.summit.dp.workflow.pending;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.dp.session.InMemorySessionDraftImageStore;
import com.summit.dp.session.application.port.SessionAttachmentStore;
import com.summit.dp.session.infrastructure.attachment.LocalSessionAttachmentStore;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.utils.UploadRules;
import com.summit.dp.turn.domain.model.SubmitMode;
import com.summit.dp.workflow.application.chat.ChatCommand;
import com.summit.dp.workflow.application.chat.ChatDocumentResolver;
import com.summit.dp.workflow.application.chat.ChatInputRules;
import com.summit.dp.workflow.infrastructure.document.DocumentExtractorRegistry;
import com.summit.dp.workflow.infrastructure.document.PlainTextExtractor;
import com.summit.dp.workflow.application.pending.*;
import com.summit.dp.workflow.domain.pending.model.PendingAttachment;
import com.summit.dp.workflow.domain.pending.model.PendingTask;
import com.summit.dp.workflow.application.chat.ChatDocumentResolverFixtures;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/**
 * 待发送队列的入队 / 修改 / 门禁契约。
 *
 * <p>这里钉住三件会悄悄坏掉的事：图片入队后**只在磁盘**、快照只给数量不给字节、
 * 修改时的交并**不能**变成「全删重建」（那会把用户保留的图一起删掉）。</p>
 */
class PendingTaskQueueTest {

    private static final long SESSION = 900L;

    @TempDir
    Path sharedDataDir;

    private final PendingTaskTestSupport.InMemoryRepository rows = new PendingTaskTestSupport.InMemoryRepository();
    private final InMemorySessionDraftImageStore drafts = new InMemorySessionDraftImageStore();
    private final PendingTaskTestSupport.InMemoryAttachmentStore files =
            new PendingTaskTestSupport.InMemoryAttachmentStore(drafts);
    private final PendingTaskTestSupport.RecordingEvents events = new PendingTaskTestSupport.RecordingEvents();
    private final PendingTaskService service =
            new PendingTaskService(rows, files, new ChatInputRules(200_000), drafts, new PendingTaskOrdering(rows), events,
                    ChatDocumentResolverFixtures.resolver(mock(SessionAttachmentStore.class),
                            new DocumentExtractorRegistry(List.of()), new ChatInputRules(200_000)),
                    mock(SessionAttachmentStore.class));

    private static ChatCommand command(String input, String... draftImageIds) {
        return new ChatCommand(input, SESSION, 7L, 3L, null, 9L, SubmitMode.AUTO,
                List.of(draftImageIds), List.of());
    }

    /** 草稿目录里先放一张图：入队只带标识，文件由附件存储搬进队列目录。 */
    private String image(String name, byte[] data) {
        return drafts.put(SESSION, name, data);
    }

    /** 原地编辑仍然收 multipart 附件：字段没变，用它补图。 */
    private static MockMultipartFile upload(String name, byte[] data) {
        return new MockMultipartFile("image", name, "image/png", data);
    }

    /** 只改内容、不动模型与执行体的编辑提交（与 {@link #command} 的取值保持同一组）。 */
    private static PendingTaskUpdate edit(String input, List<String> keepIds, MultipartFile... images) {
        return new PendingTaskUpdate(input, keepIds, List.of(images), SubmitMode.AUTO, 7L, 3L);
    }

    /**
     * 编辑态新 @ 的文档附件：正文必须真的并入待发送正文，且已消费的附件文件被删掉。
     *
     * <p>这条是 R1 的核心语义 —— 队列行固化成自包含文本，派发与重启恢复都不必回查附件；
     * 而「上传成功、正文里没有」的文件没有任何读者，必须在同一笔成功后清掉。</p>
     */
    @Test
    void updateAppendsNewDocumentTextAndConsumesTheAttachment() {
        LocalSessionAttachmentStore attachments =
                new LocalSessionAttachmentStore(sharedDataDir.toString(), new ObjectMapper());
        PendingTaskService editing = new PendingTaskService(rows, files, new ChatInputRules(200_000), drafts,
                new PendingTaskOrdering(rows), events,
                ChatDocumentResolverFixtures.resolver(attachments, plainTextRegistry(), new ChatInputRules(200_000)),
                attachments);

        editing.enqueue(SESSION, command("先入队"));
        PendingTask first = rows.findBySession(SESSION).getFirst();
        String docId = attachments.store(SESSION,
                UploadRules.requireSupportedDocument("补充.md", ""), "补充.md",
                "补充说明正文".getBytes(StandardCharsets.UTF_8)).id();

        editing.update(SESSION, String.valueOf(first.getId()),
                new PendingTaskUpdate("改了文字", null, List.of(), List.of(docId), SubmitMode.AUTO, 7L, 3L));

        PendingTask updated = rows.findBySession(SESSION).getFirst();
        assertTrue(updated.getInput().startsWith("改了文字\n\n[文档: 补充.md]\n```\n"),
                "新文档正文必须追加在用户文字之后: " + updated.getInput());
        assertTrue(updated.getInput().contains("补充说明正文"));
        assertTrue(attachments.locate(SESSION, docId).isEmpty(), "已消费的会话附件必须删掉");
    }

    private static DocumentExtractorRegistry plainTextRegistry() {
        return new DocumentExtractorRegistry(List.of(new PlainTextExtractor()));
    }

    @Test
    void enqueueKeepsImagesOnDiskAndSnapshotOnlyReportsCount() {
        String pendingId = service.enqueue(SESSION, command("这两张图有什么区别",
                image("a.png", new byte[]{1, 2, 3}), image("b.png", new byte[]{4, 5})));

        PendingTaskSnapshot snapshot = service.snapshot(SESSION);
        assertEquals(1, snapshot.entries().size());
        PendingTaskSnapshot.Entry entry = snapshot.entries().getFirst();
        assertEquals(pendingId, entry.id());
        assertEquals(2, entry.attachments().size());
        assertTrue(entry.attachments().stream().allMatch(attachment -> attachment.name().endsWith(".png")));
        assertEquals("PENDING", entry.status());
        assertEquals(2, files.fileCount());
        assertFalse(files.relPaths().iterator().next().contains("base64"));
    }

    @Test
    void updateMergesRetainedAttachmentsAndDeletesOnlyFilteredOnes() {
        service.enqueue(SESSION, command("先这样", image("a.png", new byte[]{1, 2, 3})));
        PendingTask first = rows.findBySession(SESSION).getFirst();
        String keptId = first.getAttachments().getFirst().id();
        String keptPath = first.getAttachments().getFirst().relPath();

        // 保留 a 再补一张新图：结果是「旧的没白传 + 新的进来了」，不是全删重建。
        service.update(SESSION, String.valueOf(first.getId()), edit("两张都看", List.of(keptId),
                upload("c.png", new byte[]{9, 9})));
        PendingTask merged = rows.findBySession(SESSION).getFirst();
        assertEquals("两张都看", merged.getInput());
        assertEquals(2, merged.getAttachments().size());
        assertTrue(merged.getAttachments().stream().anyMatch(attachment -> attachment.id().equals(keptId)),
                "被保留的附件必须还在");
        assertTrue(files.relPaths().contains(keptPath), "保留的附件不能落到磁盘上被删掉再重建");
        assertEquals(2, files.fileCount());

        // 只保留后加的那张：被过滤掉的那张文件必须真的从磁盘消失，另一张不受影响。
        String addedId = merged.getAttachments().stream()
                .map(PendingAttachment::id)
                .filter(id -> !id.equals(keptId))
                .findFirst().orElseThrow();
        service.update(SESSION, String.valueOf(first.getId()), edit("只看新的", List.of(addedId)));
        PendingTask trimmed = rows.findBySession(SESSION).getFirst();
        assertEquals(1, trimmed.getAttachments().size());
        assertEquals(addedId, trimmed.getAttachments().getFirst().id());
        assertEquals(1, files.fileCount(), "被过滤掉的那张必须从磁盘删除");
    }

    @Test
    void enqueueRejectedWhileTaskAwaitingConfirm() {
        service.enqueue(SESSION, command("第一条"));
        PendingTask task = rows.findBySession(SESSION).getFirst();
        task.markAwaitingConfirm(Instant.now());

        ClientException rejected = assertThrows(ClientException.class,
                () -> service.enqueue(SESSION, command("第二条")));
        assertTrue(rejected.getMessage().contains("上次未发送"));
    }

    @Test
    void enqueueRejectedWhileTaskPaused() {
        service.enqueue(SESSION, command("第一条"));
        PendingTask task = rows.findBySession(SESSION).getFirst();
        task.fail("模型调用失败", Instant.now());

        ClientException rejected = assertThrows(ClientException.class,
                () -> service.enqueue(SESSION, command("第二条")));
        assertTrue(rejected.getMessage().contains("发送失败"));
    }

    @Test
    void confirmMakesAwaitingTaskDispatchableAgain() {
        service.enqueue(SESSION, command("第一条"));
        PendingTask task = rows.findBySession(SESSION).getFirst();
        task.markAwaitingConfirm(Instant.now());

        service.confirm(SESSION, String.valueOf(task.getId()));

        assertEquals("PENDING", rows.findBySession(SESSION).getFirst().getStatus().name());
        assertTrue(rows.findBySession(SESSION).getFirst().dispatchable());
    }

    @Test
    void updateOverwritesModelAgentAndPlanFlagOnTheSameRow() {
        service.enqueue(SESSION, command("先这样"));

        // 编辑面板总能算出当前界面的选择，所以这三项是整笔覆盖：清成「不指定」也得落库。
        service.update(SESSION, String.valueOf(rows.findBySession(SESSION).getFirst().getId()),
                new PendingTaskUpdate("换了执行体", null, List.of(), SubmitMode.PLAN, 11L, null));

        PendingTask updated = rows.findBySession(SESSION).getFirst();
        assertEquals("换了执行体", updated.getInput());
        assertEquals(SubmitMode.PLAN, updated.getMode(), "发送意图必须跟着这次编辑落库");
        assertEquals(11L, updated.getModelId());
        assertNull(updated.getAgentId(), "清回「不指定」必须真的变成 null，不能被当成「不改」");
    }

    @Test
    void updateRejectsNonPositiveAgentId() {
        service.enqueue(SESSION, command("先这样"));
        String pendingId = String.valueOf(rows.findBySession(SESSION).getFirst().getId());

        ClientException rejected = assertThrows(ClientException.class, () -> service.update(SESSION, pendingId,
                new PendingTaskUpdate("文本", null, List.of(), SubmitMode.AUTO, 7L, 0L)));
        assertTrue(rejected.getMessage().contains("执行体标识不合法"));
    }

    @Test
    void updateWithoutKeepIdsLeavesAttachmentsUntouched() {
        service.enqueue(SESSION, command("先这样", image("a.png", new byte[]{1, 2, 3})));
        PendingTask first = rows.findBySession(SESSION).getFirst();
        String keptId = first.getAttachments().getFirst().id();

        // 只改文字时前端不带 keepAttachmentIds：语义是「附件不动」，不是「全丢」。
        service.update(SESSION, String.valueOf(first.getId()), edit("只改文字", null));

        PendingTask updated = rows.findBySession(SESSION).getFirst();
        assertEquals("只改文字", updated.getInput());
        assertEquals(1, updated.getAttachments().size());
        assertEquals(keptId, updated.getAttachments().getFirst().id());
        assertEquals(1, files.fileCount(), "附件不动就不能有文件被删");
    }

    @Test
    void readAttachmentReturnsStoredBytesAndRejectsForeignScope() {
        String pendingId = service.enqueue(SESSION, command("看这张", image("a.png", new byte[]{7, 8, 9})));
        String attachmentId = rows.findBySession(SESSION).getFirst().getAttachments().getFirst().id();

        PendingAttachmentContent content = service.readAttachment(SESSION, pendingId, attachmentId);
        assertEquals("a.png", content.name());
        assertEquals("image/png", content.mime());
        assertArrayEquals(new byte[]{7, 8, 9}, content.data());

        // 换个会话 id 就够不着：附件 id 是可猜的十六位串，不校验等于把别人的图挂到自己的地址上。
        ClientException foreign = assertThrows(ClientException.class,
                () -> service.readAttachment(SESSION + 1, pendingId, attachmentId));
        assertTrue(foreign.getMessage().contains("不属于该会话"));

        ClientException unknown = assertThrows(ClientException.class,
                () -> service.readAttachment(SESSION, pendingId, "ffffffffffffffff"));
        assertTrue(unknown.getMessage().contains("不存在"));
    }

    @Test
    void attachmentPathCannotEscapeSessionDirectory() {
        ClientException rejected = assertThrows(ClientException.class,
                () -> new PendingAttachment("a1b2c3d4e5f60718", "x.png", "image/png", 3,
                        "../../etc/passwd"));
        assertTrue(rejected.getMessage().contains("路径不合法"));
    }

    @Test
    void cancelRemovesRowAndFiles() {
        String pendingId = service.enqueue(SESSION, command("不要了", image("a.png", new byte[]{1})));
        assertEquals(1, files.fileCount());

        service.cancel(SESSION, pendingId);

        assertFalse(service.hasPending(SESSION));
        assertEquals(0, files.fileCount());
    }

    /**
     * 上一轮失败：队头暂停、整队等用户处理，不能让第二条顶上来自己发。
     *
     * <p>「继续」之后队列必须立刻重新可派发（不用等兜底扫描），所以这里直接断言 {@code claim}。</p>
     */
    @Test
    void failedTurnPausesTheHeadAndHoldsTheWholeQueue() {
        String firstId = service.enqueue(SESSION, command("第一条"));
        service.enqueue(SESSION, command("第二条"));

        service.pauseForFailedTurn(SESSION);

        PendingTaskSnapshot paused = service.snapshot(SESSION);
        assertTrue(paused.paused(), "失败暂停必须让面板出现「继续」入口");
        assertEquals("PAUSED", paused.entries().getFirst().status());
        assertEquals(PendingTaskService.PAUSED_BY_FAILED_TURN, paused.failure());
        assertTrue(service.claim(SESSION).isEmpty(), "队头停着的时候整队都不能派发");

        service.confirm(SESSION, firstId);

        assertEquals(firstId, String.valueOf(service.claim(SESSION).orElseThrow().getId()));
    }

    /** 暂停只发生一次：队头已经因为停止而暂停，后续的失败不能再覆盖用户看到的第一个原因。 */
    @Test
    void pauseReasonsAreNotOverwrittenOnceTheHeadIsStopped() {
        service.enqueue(SESSION, command("第一条"));

        service.pauseForStop(SESSION);
        service.pauseForFailedTurn(SESSION);

        assertEquals(PendingTaskService.PAUSED_BY_STOP, service.snapshot(SESSION).failure());
    }

    /** 每一次队列变更都必须通知界面：漏一条，面板就会留着一条库里已经不存在的消息。 */
    @Test
    void everyQueueMutationNotifiesTheSession() {
        String pendingId = service.enqueue(SESSION, command("先排队一条"));
        assertEquals(List.of(SESSION), changedSessions(), "入队必须通知界面回查");

        service.pauseForStop(SESSION);
        assertEquals(2, changedSessions().size(), "停止后队头被暂停，界面要看到原因");

        service.resume(SESSION);
        assertEquals(3, changedSessions().size(), "继续后回到可派发");

        service.cancel(SESSION, pendingId);
        assertEquals(4, changedSessions().size(), "撤销必须让面板立刻少一条");
        assertTrue(service.snapshot(SESSION).entries().isEmpty());
    }

    /** 写失败没有变化可通知：这时发事件只会让界面白拉一次，还会把错误状态洗成正常。 */
    @Test
    void rejectedWritesDoNotNotify() {
        assertThrows(ClientException.class, () -> service.enqueue(SESSION, command("超".repeat(300_000))));
        assertTrue(events.queueChanges().isEmpty());
    }

    /** 重排把指定那条顶到队头：派发立刻跟着换人，且必须通知界面回查。 */
    @Test
    void reorderPromotesTheGivenHeadAndNotifies() {
        service.enqueue(SESSION, command("第一条"));
        service.enqueue(SESSION, command("第二条"));
        List<String> current = ids();
        service.reorder(SESSION, List.of(current.get(1), current.get(0)));

        assertEquals(List.of(current.get(1), current.get(0)), ids());
        assertEquals(current.get(1), String.valueOf(service.claim(SESSION).orElseThrow().getId()),
                "队头换了人，派发必须跟着换");
        assertEquals(SESSION, changedSessions().getLast(), "重排也是队列变更，必须让面板回查");
    }

    /** 客户端列表过期（少一条 / 多一条 / 重复 id）一律拒绝，且一行都不许写。 */
    @Test
    void reorderRejectsStaleOrDuplicateIdLists() {
        String firstId = service.enqueue(SESSION, command("第一条"));
        String secondId = service.enqueue(SESSION, command("第二条"));
        List<String> before = ids();

        ClientException missing = assertThrows(ClientException.class,
                () -> service.reorder(SESSION, List.of(firstId)));
        assertTrue(missing.getMessage().contains("队列已变化"));
        ClientException duplicated = assertThrows(ClientException.class,
                () -> service.reorder(SESSION, List.of(firstId, firstId)));
        assertTrue(duplicated.getMessage().contains("队列已变化"));
        ClientException foreign = assertThrows(ClientException.class,
                () -> service.reorder(SESSION, List.of(firstId, "2107000000000009999")));
        assertTrue(foreign.getMessage().contains("队列已变化"));
        assertEquals(before, ids(), "被拒绝的重排不能改库");
        assertTrue(secondId.compareTo(firstId) > 0);
    }

    /** 暂停项挡着整队时不许靠重排把它挪到后面：那等于给队头门禁开后门。 */
    @Test
    void reorderRejectedWhileTheQueueHasAPausedRow() {
        String firstId = service.enqueue(SESSION, command("第一条"));
        String secondId = service.enqueue(SESSION, command("第二条"));
        service.pauseForStop(SESSION);

        ClientException rejected = assertThrows(ClientException.class,
                () -> service.reorder(SESSION, List.of(secondId, firstId)));
        assertTrue(rejected.getMessage().contains("请先继续或撤销"));
    }

    private List<String> ids() {
        return rows.findBySession(SESSION).stream().map(task -> String.valueOf(task.getId())).toList();
    }

    private List<Long> changedSessions() {
        return events.queueChanges().stream().map(PendingQueueChanged::sessionId).toList();
    }
}
