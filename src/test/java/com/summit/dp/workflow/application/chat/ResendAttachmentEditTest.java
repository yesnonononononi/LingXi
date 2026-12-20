package com.summit.dp.workflow.application.chat;

import cn.hutool.core.codec.Base64;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.ContextSpec;
import com.summit.core.agent.Execution;
import com.summit.core.agent.Image;
import com.summit.core.conf.TextModelConfig;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.core.conversation.message.content.ImageContent;
import com.summit.core.runtime.loop.ExecutionRepository;
import com.summit.ddd.application.vo.Result;
import com.summit.dp.model.application.service.ModelService;
import com.summit.dp.model.application.vo.RuntimeModel;
import com.summit.dp.session.InMemorySessionAttachmentStore;
import com.summit.dp.session.application.port.SessionAttachmentStore;
import com.summit.dp.session.application.service.ModelContextService;
import com.summit.dp.session.infrastructure.attachment.LocalSessionAttachmentStore;
import com.summit.dp.session.application.service.SessionMessageQueryService;
import com.summit.dp.session.application.service.SessionService;
import com.summit.dp.session.domain.model.ChatInputSchema;
import com.summit.dp.session.domain.model.ImageReviewSchema;
import com.summit.dp.session.domain.model.MessageAttachment;
import com.summit.dp.session.domain.repo.MessageRepository;
import com.summit.dp.session.domain.repo.SessionRepository;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.utils.UploadRules;
import com.summit.dp.shared.vo.SessionMessageVO;
import com.summit.dp.shared.vo.SessionVO;
import com.summit.dp.toolcall.domain.repo.ToolCallRepository;
import com.summit.dp.turn.application.service.ChatTurnService;
import com.summit.dp.turn.domain.model.ChatTurn;
import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import com.summit.dp.user_configs.application.service.SettingsProvider;
import com.summit.dp.user_configs.application.vo.SettingsView;
import com.summit.dp.workflow.application.chat.RequestPreparer.PreparedResend;
import com.summit.dp.workflow.application.chat.ResendTargetResolver.ResendTarget;
import com.summit.dp.workflow.infrastructure.document.DocumentExtractorRegistry;
import com.summit.dp.workflow.infrastructure.document.PlainTextExtractor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 重发编辑附件：保留哪些、丢弃哪些、补传哪些，以及字节的收尾。
 *
 * <p>附件身份只有一种 —— 会话附件标识（图片、Office 文档与纯文本同在一层）。历史里内嵌 base64 或
 * 外链地址的旧格式提问没有标识，编辑无从下手，一律明确拒绝：静默沿用等于换了图，静默丢弃等于丢了上下文。</p>
 *
 * <p>额度（图片 9 张 / 文档 5 个、单文件体积）必须落在「保留 + 新增 + 评论图」的合计上，且在落盘之前判完；
 * 被丢弃的原附件在受理提交后才删字节，本次新落盘的附件在受理没走成时回收。</p>
 */
class ResendAttachmentEditTest {

    private static final long SESSION_ID = 10L;
    private static final long MESSAGE_ID = 30L;
    private static final long TURN_ID = 20L;
    private static final long EXECUTION_ID = 100L;
    private static final long MODEL_ID = 7L;

    private final SessionMessageQueryService messages = mock(SessionMessageQueryService.class);
    private final ChatTurnService turns = mock(ChatTurnService.class);
    private final ExecutionRepository executions = mock(ExecutionRepository.class);
    private final InMemorySessionAttachmentStore store = new InMemorySessionAttachmentStore();

    @Test
    @DisplayName("旧格式提问（正文里内嵌图片、没有附件标识）的重发明确拒绝，不沿用也不悄悄丢弃")
    void legacyInlineImageQuestionIsRejected() {
        stubRead(List.of(Image.from("QUJD", "image/jpeg")), List.of(), List.of());

        ClientException failure = assertThrows(ClientException.class,
                () -> resolver().resolve(resend("改写后的提问", null, List.of())));
        assertTrue(failure.getMessage().contains("旧格式"), failure.getMessage());
    }

    @Test
    @DisplayName("保留标识缺省＝原附件全部保留，顺序仍是原提问里的顺序")
    void omittedKeepRetainsEveryOriginalAttachmentInOriginalOrder() {
        MessageAttachment image = stored(UploadRules.requireSupportedImage("image/png"), "panel.png", new byte[]{1});
        MessageAttachment document = stored(UploadRules.requireSupportedDocument("note.md", ""), "note.md", bytes("说明"));
        stubRead(List.of(), List.of(image, document), List.of());

        ResendTarget target = resolver().resolve(resend("改写后的提问", null, List.of()));

        assertEquals(List.of(image.id(), document.id()), target.keptAttachmentIds());
        assertTrue(target.droppedAttachmentIds().isEmpty());
    }

    @Test
    @DisplayName("保留标识显式给空＝原附件全部丢弃，丢弃的标识交出去删字节")
    void explicitEmptyKeepDropsEveryOriginalAttachment() {
        MessageAttachment image = stored(UploadRules.requireSupportedImage("image/png"), "panel.png", new byte[]{1});
        MessageAttachment document = stored(UploadRules.requireSupportedDocument("note.md", ""), "note.md", bytes("说明"));
        stubRead(List.of(), List.of(image, document), List.of());

        ResendTarget target = resolver().resolve(resend("改写后的提问", List.of(), List.of()));

        assertTrue(target.keptAttachmentIds().isEmpty());
        assertEquals(List.of(image.id(), document.id()), target.droppedAttachmentIds());
    }

    @Test
    @DisplayName("保留子集按原附件顺序参与最终集合，请求给的顺序不改写提问")
    void keptSubsetKeepsTheOriginalOrder() {
        MessageAttachment image = stored(UploadRules.requireSupportedImage("image/png"), "panel.png", new byte[]{1});
        MessageAttachment document = stored(UploadRules.requireSupportedDocument("note.md", ""), "note.md", bytes("说明"));
        stubRead(List.of(), List.of(image, document), List.of());

        ResendTarget target = resolver().resolve(resend("改写后的提问", List.of(document.id(), image.id()), List.of()));

        assertEquals(List.of(image.id(), document.id()), target.keptAttachmentIds(), "图片顺序对模型是语义");
        assertTrue(target.droppedAttachmentIds().isEmpty());
    }

    @Test
    @DisplayName("保留标识必须属于原提问：伪造的标识明确失败，不静默忽略也不偷偷加进去")
    void keepMustBelongToTheOriginalQuestion() {
        MessageAttachment image = stored(UploadRules.requireSupportedImage("image/png"), "panel.png", new byte[]{1});
        stubRead(List.of(), List.of(image), List.of());

        ClientException failure = assertThrows(ClientException.class,
                () -> resolver().resolve(resend("改写后的提问", List.of(image.id(), "不属于任何提问"), List.of())));
        assertEquals("保留的附件不属于该提问", failure.getMessage());
    }

    @Test
    @DisplayName("判空按编辑后的集合算：删光附件又清空正文的请求被拒，不按原附件放行")
    void blankInputAfterDroppingEveryAttachmentIsRejected() {
        MessageAttachment image = stored(UploadRules.requireSupportedImage("image/png"), "panel.png", new byte[]{1});
        stubRead(List.of(), List.of(image), List.of());

        ClientException failure = assertThrows(ClientException.class,
                () -> resolver().resolve(resend("   ", List.of(), List.of())));
        assertEquals("待发送内容不能为空", failure.getMessage());
    }

    @Test
    @DisplayName("新增附件排在保留的原附件之后：图片进图片位，文档抽正文进模型正文")
    void newUploadsFollowKeptAttachments(@TempDir Path tempDir) {
        // 文档正文从盘上抽取，这里用真实落盘的附件存储（内存存储没有可读路径）。
        LocalSessionAttachmentStore local = new LocalSessionAttachmentStore(tempDir.toString(), new ObjectMapper());
        byte[] keptImageBytes = {1, 1};
        MessageAttachment keptImage = MessageAttachment.fromStored(local.store(SESSION_ID,
                UploadRules.requireSupportedImage("image/png"), "panel.png", keptImageBytes), null);
        MessageAttachment keptDocument = MessageAttachment.fromStored(local.store(SESSION_ID,
                UploadRules.requireSupportedDocument("note.md", ""), "note.md", bytes("保留文档正文")), null);
        stubRead(List.of(), List.of(keptImage, keptDocument), List.of());
        byte[] newImageBytes = {2, 2};

        ResendCommand command = resend("改写后的提问", null, List.of(
                new MockMultipartFile("attachment", "shot.png", "image/png", newImageBytes),
                new MockMultipartFile("attachment", "spec.md", "", bytes("新增文档正文"))));
        PreparedResend prepared = preparer(local, true).prepareForResend(command, resolver().resolve(command));

        assertEquals(2, prepared.storedAttachmentIds().size(), "两个新上传都落成了会话附件");
        prepared.storedAttachmentIds().forEach(id -> assertTrue(local.locate(SESSION_ID, id).isPresent(),
                "本次新落盘的附件在受理提交前不得被删"));
        assertTrue(local.locate(SESSION_ID, keptImage.id()).isPresent(), "保留的原附件也不得被删");
        UserMessageEntity modelMessage = prepared.context().pendingUserMessage();
        assertEquals(List.of(Base64.encode(keptImageBytes), Base64.encode(newImageBytes)), imageData(modelMessage),
                "图片顺序＝保留的原图在前、新上传的在后");
        assertTrue(modelMessage.text().contains("保留文档正文"));
        assertTrue(modelMessage.text().contains("新增文档正文"));
    }

    @Test
    @DisplayName("额度先算后存：保留图已满 9 张时再传一张图被拒，会话附件目录一个文件都没多")
    void imageBudgetIsCheckedBeforeStoring() {
        stubRead(List.of(), images(9), List.of());
        ResendCommand command = resend("改写后的提问", null,
                List.of(new MockMultipartFile("attachment", "extra.png", "image/png", new byte[]{9})));

        ClientException failure = assertThrows(ClientException.class,
                () -> preparer(true).prepareForResend(command, resolver().resolve(command)));
        assertEquals("每条消息最多上传 9 张图片", failure.getMessage());
        assertEquals(0, store.count(SESSION_ID), "被拒的重发不得在会话附件目录里留下无主文件");
    }

    @Test
    @DisplayName("文档额度同样先算后存：保留 5 个文档时再传一个被拒，目录无残留")
    void documentBudgetIsCheckedBeforeStoring() {
        stubRead(List.of(), documents(5), List.of());
        ResendCommand command = resend("改写后的提问", null,
                List.of(new MockMultipartFile("attachment", "extra.md", "", bytes("第六个文档"))));

        ClientException failure = assertThrows(ClientException.class,
                () -> preparer(true).prepareForResend(command, resolver().resolve(command)));
        assertEquals("每条消息最多附带 5 个文档附件", failure.getMessage());
        assertEquals(0, store.count(SESSION_ID));
    }

    @Test
    @DisplayName("原提问的评论图也占图片张数：8 张保留图加 2 张评论图的重发被拒")
    void schemaImagesCountTowardTheSameImageBudget() {
        ImageReviewSchema review = new ImageReviewSchema(new ImageReviewSchema.ImageRef(null, "archived1", "panel.png"),
                List.of(new ImageReviewSchema.Item(new ImageReviewSchema.ImageRef(null, "archived2", "crop.png"),
                        new ImageReviewSchema.NormalizedRect(0.1, 0.2, 0.3, 0.4), "图标缩小")));
        stubRead(List.of(), images(8), List.of(review));
        ResendCommand command = resend("改写后的提问", null, List.of());

        ClientException failure = assertThrows(ClientException.class,
                () -> preparer(true).prepareForResend(command, resolver().resolve(command)));
        assertEquals("每条消息最多上传 9 张图片", failure.getMessage());
        assertEquals(0, store.count(SESSION_ID));
    }

    @Test
    @DisplayName("本次新落盘的附件在受理前失败时连字节一起回收")
    void storedAttachmentsAreRecycledWhenPreparationFails() {
        stubRead(List.of(), List.of(), List.of());
        ResendCommand command = resend("改写后的提问", null,
                List.of(new MockMultipartFile("attachment", "shot.png", "image/png", new byte[]{5})));

        ClientException failure = assertThrows(ClientException.class,
                () -> preparer(false).prepareForResend(command, resolver().resolve(command)));
        assertTrue(failure.getMessage().contains("识图"), failure.getMessage());
        assertEquals(0, store.count(SESSION_ID), "解析没走完的新上传附件不得留在会话附件目录");
    }

    @Test
    @DisplayName("原提问落库的 Schema 直接复用：不重搬字节，评论图照旧进模型通道")
    void originalSchemasAreReusedWithoutReArchiving() {
        String primaryId = store.store(SESSION_ID, UploadRules.requireSupportedImage("image/png"),
                "panel.png", new byte[]{1, 2}).id();
        String cropId = store.store(SESSION_ID, UploadRules.requireSupportedImage("image/png"),
                "crop.png", new byte[]{3, 4}).id();
        ImageReviewSchema schema = new ImageReviewSchema(
                new ImageReviewSchema.ImageRef(null, primaryId, "panel.png"),
                List.of(new ImageReviewSchema.Item(new ImageReviewSchema.ImageRef(null, cropId, "crop.png"),
                        new ImageReviewSchema.NormalizedRect(0.1, 0.2, 0.3, 0.4), "按钮间距太挤")));
        stubRead(List.of(), List.of(), List.of(schema));
        ResendCommand command = resend("", null, List.of());

        RuntimeContext context = preparer(true).prepareForResend(command, resolver().resolve(command)).context();

        assertEquals(List.of(schema), context.inputSchemas(), "重发落的还是原提问那份 Schema");
        assertEquals(2, store.count(SESSION_ID), "复用已归档附件，不得为评论图再搬一次字节");
        assertEquals(2, imageData(context.pendingUserMessage()).size(), "主图 + 一张评论图照旧进模型通道");
        assertTrue(context.userAttachments().isEmpty());
    }

    @Test
    @DisplayName("被丢弃的原附件跟着受理事务提交才删除：事务内还能读到，提交后连字节消失")
    void droppedAttachmentsAreDeletedOnlyAfterTheAdmissionCommits() {
        MessageAttachment dropped = stored(UploadRules.requireSupportedDocument("note.md", ""), "note.md",
                bytes("被丢弃的文档"));
        ResendTarget target = new ResendTarget(TURN_ID, List.of(), new ResendSnapshot("当时的系统提示词", List.of()),
                List.of(), List.of(dropped.id()), List.of());
        RuntimeContext context = RuntimeContextTestSupport.bare(
                ExecutionContext.root(SESSION_ID, "900", null, MODEL_ID, AgentPermissionMode.FULL_ACCESS));
        ConversationRollbackService rollback = rollbackService();

        TransactionSynchronizationManager.initSynchronization();
        try {
            rollback.rollbackAndAdmit(context, target);
            assertTrue(store.has(SESSION_ID, dropped.id()), "受理未提交时那条提问还在历史里，附件不能先消失");
            TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
            assertFalse(store.has(SESSION_ID, dropped.id()), "提交后被丢弃的附件没有读者，必须连字节删除");
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private ConversationRollbackService rollbackService() {
        MessageRepository messageRepository = mock(MessageRepository.class);
        ToolCallRepository toolCalls = mock(ToolCallRepository.class);
        ChatTurnService chatTurns = mock(ChatTurnService.class);
        ModelContextService modelContext = mock(ModelContextService.class);
        PreparedChatExecutor executor = mock(PreparedChatExecutor.class);
        SessionRepository sessions = mock(SessionRepository.class);
        when(chatTurns.rollbackFrom(SESSION_ID, TURN_ID)).thenReturn(List.of());
        when(sessions.findById(SESSION_ID)).thenReturn(Optional.of(
                com.summit.dp.session.domain.model.Session.builder().id(SESSION_ID).build()));
        when(executor.admit(any())).thenAnswer(call -> call.getArgument(0));
        return new ConversationRollbackService(messageRepository, toolCalls, chatTurns, modelContext,
                executor, sessions, store);
    }

    private List<MessageAttachment> images(int count) {
        return IntStream.range(0, count)
                .mapToObj(index -> new MessageAttachment("img" + index, "panel" + index + ".png", "png", 4, null))
                .toList();
    }

    private List<MessageAttachment> documents(int count) {
        return IntStream.range(0, count)
                .mapToObj(index -> new MessageAttachment("doc" + index, "note" + index + ".md", "md", 4, null))
                .toList();
    }

    private MessageAttachment stored(UploadRules.ResolvedAttachmentType type, String name, byte[] data) {
        return MessageAttachment.fromStored(store.store(SESSION_ID, type, name, data), null);
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static List<String> imageData(UserMessageEntity message) {
        return message.getContent().stream()
                .filter(ImageContent.class::isInstance)
                .map(content -> ((ImageContent) content).getImage().getBase64Data())
                .toList();
    }

    private static ResendCommand resend(String input, List<String> keepAttachmentIds, List<MultipartFile> uploads) {
        return new ResendCommand(MESSAGE_ID, SESSION_ID, input, keepAttachmentIds, uploads);
    }

    private ResendTargetResolver resolver() {
        return new ResendTargetResolver(messages, turns, executions);
    }

    /** 目标轮次是一条普通用户提问：没有旧格式图片，轮的归属与执行快照都齐全。 */
    private void stubRead(List<Image> images, List<MessageAttachment> attachments, List<ChatInputSchema> schemas) {
        when(messages.findUserMessage(MESSAGE_ID)).thenReturn(Result.success(
                new SessionMessageQueryService.UserMessageRead(SessionMessageVO.builder()
                        .id(MESSAGE_ID).turnId(TURN_ID).sessionId(SESSION_ID).type("USER").build(),
                        images, attachments, schemas)));
        when(turns.findByIds(List.of(TURN_ID))).thenReturn(Map.of(TURN_ID,
                ChatTurn.builder().id(TURN_ID).sessionId(SESSION_ID).executionId(EXECUTION_ID).build()));
        when(executions.findById(String.valueOf(EXECUTION_ID))).thenReturn(Optional.of(Execution.builder()
                .id(String.valueOf(EXECUTION_ID))
                .agentRequest(AgentRequest.builder().contextSpec(ContextSpec.builder()
                        .systemPrompt("当时的系统提示词").memory(List.of())
                        .context(List.of(UserMessageEntity.from("原问题"))).build()).build())
                .build()));
    }

    private RequestPreparer preparer(boolean vision) {
        return preparer(store, vision);
    }

    private RequestPreparer preparer(SessionAttachmentStore attachments, boolean vision) {
        ChatInputRules rules = new ChatInputRules(200_000);
        return RequestPreparerTestSupport.builder()
                .sessionService(mockSessionService())
                .modelContextService(mockModelContextService())
                .settingsProvider(mockSettingsProvider())
                .modelService(mockModelService(vision))
                .chatInputRules(rules)
                .sessionAttachments(attachments)
                .chatDocumentResolver(ChatDocumentResolverFixtures.resolver(
                        attachments, new DocumentExtractorRegistry(List.of(new PlainTextExtractor())), rules))
                .build();
    }

    private SessionService mockSessionService() {
        SessionService sessions = mock(SessionService.class);
        when(sessions.findById(SESSION_ID)).thenReturn(Result.success(SessionVO.builder().id(SESSION_ID).build()));
        return sessions;
    }

    private ModelContextService mockModelContextService() {
        ModelContextService modelContext = mock(ModelContextService.class);
        when(modelContext.find(SESSION_ID)).thenReturn(Optional.empty());
        return modelContext;
    }

    private SettingsProvider mockSettingsProvider() {
        SettingsProvider settings = mock(SettingsProvider.class);
        when(settings.current()).thenReturn(Optional.of(SettingsView.builder()
                .modelId(MODEL_ID).teamSize(1).build()));
        return settings;
    }

    private ModelService mockModelService(boolean vision) {
        ModelService models = mock(ModelService.class);
        when(models.resolveRuntimeConfig(eq(MODEL_ID), any())).thenReturn(new RuntimeModel(
                TextModelConfig.builder().baseUrl("https://example.invalid").apiKey("k").modelName("m").build(),
                vision));
        return models;
    }
}
