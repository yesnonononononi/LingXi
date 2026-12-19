package com.summit.dp.workflow.pending;

import com.summit.dp.execution.application.service.ExecutionQueryService;
import com.summit.dp.session.InMemorySessionAttachmentStore;
import com.summit.dp.session.InMemorySessionDraftImageStore;
import com.summit.dp.session.domain.model.CodeReviewSchema;
import com.summit.dp.session.domain.model.ImageReviewSchema;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.repo.SessionRepository;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.utils.UploadRules;
import com.summit.dp.shared.vo.SessionVO;
import com.summit.dp.turn.application.service.ChatTurnService;
import com.summit.dp.turn.domain.model.SubmitMode;
import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import com.summit.dp.workflow.application.chat.ChatCommand;
import com.summit.dp.workflow.application.chat.ChatDocumentResolverFixtures;
import com.summit.dp.workflow.application.chat.ChatInputRules;
import com.summit.dp.workflow.application.chat.ExecutionContext;
import com.summit.dp.workflow.application.chat.PreparedChatExecutor;
import com.summit.dp.workflow.application.chat.RequestPreparer;
import com.summit.dp.workflow.application.chat.RuntimeContext;
import com.summit.dp.workflow.application.chat.RuntimeContextTestSupport;
import com.summit.dp.workflow.application.lifecycle.RootAdmission;
import com.summit.dp.workflow.application.pending.PendingTaskAdmission;
import com.summit.dp.workflow.application.pending.PendingTaskDispatcher;
import com.summit.dp.workflow.application.pending.PendingTaskOrdering;
import com.summit.dp.workflow.application.pending.PendingTaskService;
import com.summit.dp.workflow.application.pending.PendingTaskUpdate;
import com.summit.dp.workflow.domain.pending.model.PendingTask;
import com.summit.dp.workflow.infrastructure.document.DocumentExtractorRegistry;
import com.summit.dp.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 排队任务的输入 Schema 全链路（设计第 8 章、第 10 章验收清单第 9 条「排队入队 → 派发」）。
 *
 * <p>守三件事：草稿图在入队时就归档成会话附件（入队后草稿目录会被整目录清掉）；
 * 派发把已归档 Schema 原样还原进 {@code ChatCommand}（排队与立即发送走同一条格式化链路）；
 * 编辑时「Schema 也是内容」与入队同一口径（正文清空不拒）。</p>
 */
class PendingTaskInputSchemaFlowTest {

    private static final long SESSION = 900L;
    private static final long MODEL = 7L;
    private static final long AGENT = 3L;
    private static final String WORKSPACE = "/ws-9";

    private final PendingTaskTestSupport.InMemoryRepository rows = new PendingTaskTestSupport.InMemoryRepository();
    private final InMemorySessionDraftImageStore drafts = new InMemorySessionDraftImageStore();
    private final InMemorySessionAttachmentStore files = new InMemorySessionAttachmentStore();
    private final PendingTaskTestSupport.RecordingEvents events = new PendingTaskTestSupport.RecordingEvents();
    private final RequestPreparer requestPreparer = mock(RequestPreparer.class);
    private final PreparedChatExecutor chatExecutor = mock(PreparedChatExecutor.class);
    private final SessionExecutionRegistry registry = new SessionExecutionRegistry();
    private final ExecutionQueryService executionStates = mock(ExecutionQueryService.class);
    private final SessionRepository sessions = mock(SessionRepository.class);
    private final ChatTurnService turns = mock(ChatTurnService.class);

    private final PendingTaskService service =
            new PendingTaskService(rows, new ChatInputRules(200_000), drafts, new PendingTaskOrdering(rows), events,
                    ChatDocumentResolverFixtures.resolver(files,
                            new DocumentExtractorRegistry(List.of()), new ChatInputRules(200_000)),
                    files, sessions);
    private final PendingTaskDispatcher dispatcher = new PendingTaskDispatcher(service,
            new PendingTaskAdmission(chatExecutor, rows, registry, events),
            requestPreparer, chatExecutor, registry, executionStates, sessions,
            new RootAdmission(registry, executionStates), turns);

    @BeforeEach
    void idleRootSession() {
        when(executionStates.latestStatesBySession(any())).thenReturn(Map.of());
        when(turns.findByCommandId(any())).thenReturn(Optional.empty());
        when(sessions.findById(SESSION)).thenReturn(Optional.of(
                Session.builder().id(SESSION).rootSessionId(0L).build()));
    }

    private static ChatCommand command(String input, List<com.summit.dp.session.domain.model.ChatInputSchema> schemas) {
        return ChatCommand.builder()
                .input(input)
                .target(new ChatCommand.Target(SESSION, MODEL, WORKSPACE, null, AGENT))
                .mode(SubmitMode.AUTO)
                .attachments(ChatCommand.Attachments.empty())
                .inputSchemas(schemas)
                .build();
    }

    private ImageReviewSchema draftBackedImageReview(String primaryDraft, String cropDraft) {
        return new ImageReviewSchema(
                new ImageReviewSchema.ImageRef(primaryDraft, null, "panel.png"),
                List.of(new ImageReviewSchema.Item(
                        new ImageReviewSchema.ImageRef(cropDraft, null, "crop.png"),
                        new ImageReviewSchema.NormalizedRect(0.1, 0.2, 0.3, 0.4), "按钮间距太挤")));
    }

    @Test
    @DisplayName("入队把 Schema 的草稿图归档成会话附件，落库态 Schema 不再带 draftImageId")
    void enqueueArchivesDraftCommentImagesAndDropsDraftIds() {
        String primaryDraft = drafts.put(SESSION, "panel.png", new byte[]{1, 2, 3});
        String cropDraft = drafts.put(SESSION, "crop.png", new byte[]{4, 5});

        service.enqueue(SESSION, command("", List.of(draftBackedImageReview(primaryDraft, cropDraft))));

        PendingTask task = rows.findBySession(SESSION).getFirst();
        ImageReviewSchema persisted = (ImageReviewSchema) task.getInputSchemas().getFirst();
        assertNull(persisted.primaryImage().draftImageId(), "草稿目录入队后即清空，落库态不能再指回草稿");
        assertNotNull(persisted.primaryImage().attachmentId());
        assertTrue(files.has(SESSION, persisted.primaryImage().attachmentId()),
                "主图必须真的落成会话附件，否则派发时读不到字节");
        assertTrue(files.has(SESSION, persisted.items().getFirst().cropImage().attachmentId()));
        assertTrue(task.getAttachments().isEmpty(), "评论图不得变成普通消息附件，否则气泡里会多一份缩略图");
        assertEquals(0, drafts.count(SESSION), "归档之后草稿目录必须清干净");
    }

    @Test
    @DisplayName("派发把已归档 Schema 原样还原进 ChatCommand，排队与立即发送同一条格式化链路")
    void dispatcherRestoresPersistedSchemasIntoTheCommand() {
        CodeReviewSchema code = new CodeReviewSchema("D:/Code/LingXi/src/ChatCommand.java",
                List.of(new CodeReviewSchema.Item(18, 18, List.of("public record ChatCommand("), "补上 inputSchemas")));
        String primaryId = files.store(SESSION, UploadRules.requireSupportedImage("image/png"),
                "panel.png", new byte[]{1, 2}).id();
        String cropId = files.store(SESSION, UploadRules.requireSupportedImage("image/png"),
                "crop.png", new byte[]{3, 4}).id();
        ImageReviewSchema image = new ImageReviewSchema(new ImageReviewSchema.ImageRef(null, primaryId, "panel.png"),
                List.of(new ImageReviewSchema.Item(new ImageReviewSchema.ImageRef(null, cropId, "crop.png"),
                        new ImageReviewSchema.NormalizedRect(0.1, 0.2, 0.3, 0.4), "按钮间距太挤")));
        service.enqueue(SESSION, command("排队里带的评论", List.of(code, image)));
        List<com.summit.dp.session.domain.model.ChatInputSchema> expected =
                rows.findBySession(SESSION).getFirst().getInputSchemas();

        RuntimeContext prepared = context("e1");
        when(requestPreparer.prepare(any(ChatCommand.class))).thenReturn(prepared);
        when(chatExecutor.admit(prepared)).thenReturn(prepared.withTurnId(7L));

        dispatcher.relay(SESSION);

        ArgumentCaptor<ChatCommand> dispatched = ArgumentCaptor.forClass(ChatCommand.class);
        verify(requestPreparer).prepare(dispatched.capture());
        assertEquals(expected, dispatched.getValue().inputSchemas(),
                "派发必须原样透传已归档 Schema（图片引用是会话附件标识，直接复用）");
    }

    @Test
    @DisplayName("图片评论排队任务清空正文仍可保存修改：Schema 本身就是内容，与入队同一条判据")
    void updateKeepsImageReviewTaskWhenFreeTextIsCleared() {
        String primaryDraft = drafts.put(SESSION, "panel.png", new byte[]{1, 2, 3});
        String cropDraft = drafts.put(SESSION, "crop.png", new byte[]{4, 5});
        String pendingId = service.enqueue(SESSION, command("先看看这两处",
                List.of(draftBackedImageReview(primaryDraft, cropDraft))));

        service.update(SESSION, pendingId, new PendingTaskUpdate("", null, List.of(), SubmitMode.AUTO, AGENT));

        PendingTask updated = rows.findBySession(SESSION).getFirst();
        assertEquals("", updated.getInput(), "正文清空必须真的落成空串");
        assertEquals(1, updated.getInputSchemas().size(), "清空正文不能把评论一起丢掉");
        assertTrue(updated.getInputSchemas().getFirst() instanceof ImageReviewSchema);
    }

    @Test
    @DisplayName("图片张数在入队时一次判完：8 张普通图 + image_review（主图 + 1 裁剪）共 10 张，即拒且不留孤儿附件")
    void enqueueCountsSchemaImagesInThePhotoQuota() {
        List<String> draftIds = new ArrayList<>();
        for (int index = 0; index < 8; index++) {
            draftIds.add(drafts.put(SESSION, "shot-" + index + ".png", new byte[]{(byte) index}));
        }
        String primaryDraft = drafts.put(SESSION, "panel.png", new byte[]{1, 2, 3});
        String cropDraft = drafts.put(SESSION, "crop.png", new byte[]{4, 5});
        ChatCommand command = ChatCommand.builder()
                .input("这些图都看一下")
                .target(new ChatCommand.Target(SESSION, MODEL, WORKSPACE, null, AGENT))
                .mode(SubmitMode.AUTO)
                .attachments(ChatCommand.Attachments.of(draftIds, List.of(), List.of()))
                .inputSchemas(List.of(draftBackedImageReview(primaryDraft, cropDraft)))
                .build();

        ClientException rejected = assertThrows(ClientException.class, () -> service.enqueue(SESSION, command));

        assertEquals("每条消息最多上传 9 张图片", rejected.getMessage(),
                "图片评论的图也要算进张数：不能等到派发时才拒");
        assertEquals(0, files.count(SESSION), "被拒的入队不得留下孤儿会话附件");
        assertTrue(rows.findBySession(SESSION).isEmpty(), "被拒的入队不得留下任务行");
    }

    private static RuntimeContext context(String executionId) {
        ExecutionContext executionContext = ExecutionContext.root(SESSION, executionId,
                null, MODEL, AgentPermissionMode.FULL_ACCESS);
        return RuntimeContextTestSupport.beforeAdmission(executionContext, null, null,
                SessionVO.builder().id(SESSION).build(), List.of(), null, null,
                AgentPermissionMode.FULL_ACCESS, SubmitMode.AUTO, null);
    }
}
