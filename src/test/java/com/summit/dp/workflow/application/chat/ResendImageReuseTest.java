package com.summit.dp.workflow.application.chat;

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
import com.summit.dp.session.InMemorySessionDraftImageStore;
import com.summit.dp.session.InMemorySessionAttachmentStore;
import com.summit.dp.session.InMemorySessionDraftImageStore;
import com.summit.dp.session.application.service.ModelContextService;
import com.summit.dp.session.domain.model.MessageAttachment;
import com.summit.dp.session.domain.model.ChatInputSchema;
import com.summit.dp.session.domain.model.CodeReviewSchema;
import com.summit.dp.session.domain.model.ImageReviewSchema;
import com.summit.dp.session.infrastructure.attachment.LocalSessionAttachmentStore;
import com.summit.dp.shared.utils.UploadRules;
import com.summit.dp.workflow.infrastructure.document.DocumentExtractorRegistry;
import com.summit.dp.workflow.infrastructure.document.PlainTextExtractor;
import org.junit.jupiter.api.io.TempDir;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import com.summit.dp.session.application.service.SessionMessageQueryService;
import com.summit.dp.session.application.service.SessionService;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.vo.SessionMessageVO;
import com.summit.dp.shared.vo.SessionVO;
import com.summit.dp.turn.application.service.ChatTurnService;
import com.summit.dp.turn.domain.model.ChatTurn;
import com.summit.dp.turn.domain.model.SubmitMode;
import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import com.summit.dp.user_configs.application.service.SettingsProvider;
import com.summit.dp.user_configs.application.vo.SettingsView;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 重发沿用原提问的图片，图片字节不再随请求回传。
 *
 * <p>这条契约的由来：旧实现让前端把历史消息的 Data URL 塞回表单的 {@code imageUrl}，
 * 再由后端解析。单张图片时该字段只有一个值，Spring 的「字符串转集合」按逗号切分，
 * {@code data:image/png;base64,xxx} 被腰斩成 {@code data:image/png;base64} 与正文两段，
 * 于是「带一张图片的提问」重发必报「图片 Data URL 格式不正确」。</p>
 *
 * <p>现在守两件事：解析重发目标时把请求体里的图片<b>判为违规</b>；用户消息的图片
 * <b>只来自</b>目标消息自身。任一条被改回去，本类会红。</p>
 */
class ResendImageReuseTest {

    private static final long SESSION_ID = 10L;
    private static final long MESSAGE_ID = 30L;
    private static final long TURN_ID = 20L;
    private static final long EXECUTION_ID = 100L;
    private static final long MODEL_ID = 7L;

    private final SessionMessageQueryService messages = mock(SessionMessageQueryService.class);
    private final ChatTurnService turns = mock(ChatTurnService.class);
    private final ExecutionRepository executions = mock(ExecutionRepository.class);

    @Test
    @DisplayName("目标消息里的图片随重发目标一起取出，供新一轮复用")
    void imagesComeFromTheTargetMessage() {
        stubTarget(Image.from("QUJD", "image/jpeg"));
        ResendTargetResolver.ResendTarget target = resolver().resolve(command(null, List.of()));

        assertEquals(1, target.images().size());
        assertEquals("QUJD", target.images().getFirst().getBase64Data());
        assertEquals("image/jpeg", target.images().getFirst().getMimeType());
    }

    @Test
    @DisplayName("请求体带图片或图片地址一律拒绝：静默忽略等于允许「换了图」的假重发")
    void requestBodyImagesAreRejected() {
        stubTarget(Image.from("QUJD", "image/jpeg"));

        ClientException byUrl = assertThrows(ClientException.class,
                () -> resolver().resolve(command(null, List.of("data:image/png;base64,QUJD"))));
        assertTrue(byUrl.getMessage().contains("重发沿用原提问的图片"), byUrl.getMessage());

        ClientException byFile = assertThrows(ClientException.class, () -> resolver().resolve(
                command(List.of("draft-image-id"), List.of())));
        assertTrue(byFile.getMessage().contains("重发沿用原提问的图片"), byFile.getMessage());
    }

    @Test
    @DisplayName("命令里的图片地址不会被解析：用户消息的图片只来自目标消息")
    void requestImageAddressesAreNeverParsedIntoTheUserMessage() {
        stubTarget(Image.from("QUJD", "image/jpeg"));
        RuntimeContext context = preparer().prepareForResend(
                command(null, List.of("data:image/png;base64,REVC")),
                new ResendTargetResolver.ResendTarget(TURN_ID, List.of(),
                        new ResendSnapshot("当时的系统提示词", List.of()), List.of(Image.from("QUJD", "image/jpeg"))));

        List<Image> images = imagesOf(context.pendingUserMessage());
        assertEquals(1, images.size(), "按请求体的地址解析图片，就会把原图换成另一张");
        assertEquals("QUJD", images.getFirst().getBase64Data());
    }

    @Test
    @DisplayName("原提问本来没有图片时，重发也不去请求体里找图片")
    void targetWithoutImagesStaysWithoutImages() {
        stubTarget();
        RuntimeContext context = preparer().prepareForResend(
                command(List.of("draft-image-id"), List.of()),
                new ResendTargetResolver.ResendTarget(TURN_ID, List.of(),
                        new ResendSnapshot("当时的系统提示词", List.of()), List.of()));

        assertTrue(imagesOf(context.pendingUserMessage()).isEmpty());
    }

    @Test
    @DisplayName("重发缺少目标轮次时明确失败，不猜也不回落到请求体")
    void missingTargetFailsLoudly() {
        ClientException noTarget = assertThrows(ClientException.class,
                () -> preparer().prepareForResend(command(null, List.of()), null));
        assertTrue(noTarget.getMessage().contains("重发缺少目标轮次"), noTarget.getMessage());
    }

    @Test
    @DisplayName("原提问带有文件附件时，重发允许仅保留附件且重新为模型拼装索引或正文")
    void resendReusesOriginalDocumentAttachments(@TempDir Path tempDir) {
        LocalSessionAttachmentStore store = new LocalSessionAttachmentStore(tempDir.toString(), new ObjectMapper());
        String docId = store.store(SESSION_ID,
                UploadRules.requireSupportedDocument("note.md", ""), "note.md",
                "重发时应保留的文档正文".getBytes(StandardCharsets.UTF_8)).id();
        MessageAttachment attachment = new MessageAttachment(docId, "note.md", "md", 30L, null);

        when(messages.findUserMessage(MESSAGE_ID)).thenReturn(Result.success(
                new SessionMessageQueryService.UserMessageRead(SessionMessageVO.builder()
                        .id(MESSAGE_ID).turnId(TURN_ID).sessionId(SESSION_ID).type("USER").build(),
                        List.of(), List.of(attachment))));
        when(turns.findByIds(List.of(TURN_ID))).thenReturn(Map.of(TURN_ID,
                ChatTurn.builder().id(TURN_ID).sessionId(SESSION_ID).executionId(EXECUTION_ID).build()));
        when(executions.findById(String.valueOf(EXECUTION_ID))).thenReturn(Optional.of(Execution.builder()
                .id(String.valueOf(EXECUTION_ID))
                .agentRequest(AgentRequest.builder().contextSpec(ContextSpec.builder()
                        .systemPrompt("当时的系统提示词").memory(List.of())
                        .context(List.of(UserMessageEntity.from("原问题"))).build()).build())
                .build()));

        ChatCommand emptyInputResend = new ChatCommand("", SESSION_ID, null, null, MESSAGE_ID,
                null, SubmitMode.AUTO, List.of(), List.of());
        ResendTargetResolver.ResendTarget resolved = resolver().resolve(emptyInputResend);
        assertEquals(1, resolved.attachments().size());
        assertEquals(docId, resolved.attachments().getFirst().id());

        ChatInputRules rules = new ChatInputRules(200_000);
        RequestPreparer preparer = RequestPreparerTestSupport.builder()
                .sessionService(mockSessionService())
                .modelContextService(mockModelContextService())
                .settingsProvider(mockSettingsProvider())
                .modelService(mockModelService())
                .chatInputRules(rules)
                .sessionAttachments(store)
                .chatDocumentResolver(ChatDocumentResolverFixtures.resolver(
                        store, new DocumentExtractorRegistry(List.of(new PlainTextExtractor())), rules))
                .build();

        RuntimeContext context = preparer.prepareForResend(emptyInputResend, resolved);
        assertTrue(context.pendingUserMessage().text().contains("重发时应保留的文档正文"));
        assertEquals("", context.displayUserMessage().text());
        assertEquals(1, context.userAttachments().size());
    }

    @Test
    @DisplayName("新发上传图片收敛为会话附件：展示消息不含 Base64，重发时从附件读取重新送入模型")
    void uploadedImagesSlimDisplayEntityAndReloadOnResend(@TempDir Path tempDir) {
        LocalSessionAttachmentStore store = new LocalSessionAttachmentStore(tempDir.toString(), new ObjectMapper());
        InMemorySessionDraftImageStore drafts = new InMemorySessionDraftImageStore();
        byte[] imageBytes = {9, 8, 7, 6};
        String draftId = drafts.put(SESSION_ID, "shot.png", imageBytes);

        ChatInputRules rules = new ChatInputRules(200_000);
        RequestPreparer preparer = RequestPreparerTestSupport.builder()
                .sessionService(mockSessionService())
                .modelContextService(mockModelContextService())
                .settingsProvider(mockSettingsProvider())
                .modelService(mockModelService())
                .chatInputRules(rules)
                .chatImageResolver(new ChatImageResolver(drafts))
                .sessionAttachments(store)
                .chatDocumentResolver(ChatDocumentResolverFixtures.resolver(
                        store, new DocumentExtractorRegistry(List.of()), rules))
                .build();

        ChatCommand sendCmd = new ChatCommand("", SESSION_ID, null, null, null,
                null, SubmitMode.AUTO, List.of(draftId), List.of());
        RuntimeContext prepared = preparer.prepare(sendCmd);

        assertEquals(1, imagesOf(prepared.pendingUserMessage()).size(), "模型通道必须携带图片内容");
        assertTrue(imagesOf(prepared.displayUserMessage()).isEmpty(), "展示消息不得再内联 Base64 图片");
        assertEquals(1, prepared.userAttachments().size());
        MessageAttachment imgAttachment = prepared.userAttachments().getFirst();
        assertTrue(imgAttachment.isImage());
        assertEquals("image/png", imgAttachment.mime());
        assertTrue(store.locate(SESSION_ID, imgAttachment.id()).isPresent());

        when(messages.findUserMessage(MESSAGE_ID)).thenReturn(Result.success(
                new SessionMessageQueryService.UserMessageRead(SessionMessageVO.builder()
                        .id(MESSAGE_ID).turnId(TURN_ID).sessionId(SESSION_ID).type("USER").build(),
                        List.of(), List.of(imgAttachment))));
        when(turns.findByIds(List.of(TURN_ID))).thenReturn(Map.of(TURN_ID,
                ChatTurn.builder().id(TURN_ID).sessionId(SESSION_ID).executionId(EXECUTION_ID).build()));
        when(executions.findById(String.valueOf(EXECUTION_ID))).thenReturn(Optional.of(Execution.builder()
                .id(String.valueOf(EXECUTION_ID))
                .agentRequest(AgentRequest.builder().contextSpec(ContextSpec.builder()
                        .systemPrompt("当时的系统提示词").memory(List.of())
                        .context(List.of(UserMessageEntity.from("原问题"))).build()).build())
                .build()));

        ChatCommand resendCmd = new ChatCommand("", SESSION_ID, null, null, MESSAGE_ID,
                null, SubmitMode.AUTO, List.of(), List.of());
        ResendTargetResolver.ResendTarget resolved = resolver().resolve(resendCmd);
        RuntimeContext resent = preparer.prepareForResend(resendCmd, resolved);

        assertEquals(1, imagesOf(resent.pendingUserMessage()).size(), "重发时必须从会话附件目录读回图片送给模型");
        assertTrue(imagesOf(resent.displayUserMessage()).isEmpty(), "重发后的展示消息仍不内联 Base64");
        assertEquals(1, resent.userAttachments().size());
        assertEquals(imgAttachment.id(), resent.userAttachments().getFirst().id());
    }

    @Test
    @DisplayName("请求自带 Schema 一律拒绝：重发沿用原提问的结构化评论，不支持重新提交评论")
    void requestSchemasAreRejectedOnResend() {
        stubTarget(Image.from("QUJD", "image/jpeg"));

        ClientException rejected = assertThrows(ClientException.class, () -> resolver().resolve(
                ChatCommand.builder()
                        .input("改写后的提问")
                        .target(new ChatCommand.Target(SESSION_ID, null, null, MESSAGE_ID, null))
                        .mode(SubmitMode.AUTO)
                        .inputSchemas(List.of(codeReview()))
                        .build()));
        assertEquals("重发沿用原提问的结构化评论，不支持重新提交评论", rejected.getMessage());
    }

    @Test
    @DisplayName("重发沿用原提问落库的 Schema：attachmentId 直接复用，不重新搬字节")
    void resendReusesPersistedSchemasWithAttachmentIds() {
        InMemorySessionAttachmentStore store = new InMemorySessionAttachmentStore();
        String primaryId = store.store(SESSION_ID, UploadRules.requireSupportedImage("image/png"),
                "panel.png", new byte[]{1, 2}).id();
        String cropId = store.store(SESSION_ID, UploadRules.requireSupportedImage("image/png"),
                "crop.png", new byte[]{3, 4}).id();
        ImageReviewSchema schema = new ImageReviewSchema(
                new ImageReviewSchema.ImageRef(null, primaryId, "panel.png"),
                List.of(new ImageReviewSchema.Item(new ImageReviewSchema.ImageRef(null, cropId, "crop.png"),
                        new ImageReviewSchema.NormalizedRect(0.1, 0.2, 0.3, 0.4), "按钮间距太挤")));

        when(messages.findUserMessage(MESSAGE_ID)).thenReturn(Result.success(
                new SessionMessageQueryService.UserMessageRead(SessionMessageVO.builder()
                        .id(MESSAGE_ID).turnId(TURN_ID).sessionId(SESSION_ID).type("USER").build(),
                        List.of(), List.of(), List.of(schema))));
        when(turns.findByIds(List.of(TURN_ID))).thenReturn(Map.of(TURN_ID,
                ChatTurn.builder().id(TURN_ID).sessionId(SESSION_ID).executionId(EXECUTION_ID).build()));
        when(executions.findById(String.valueOf(EXECUTION_ID))).thenReturn(Optional.of(Execution.builder()
                .id(String.valueOf(EXECUTION_ID))
                .agentRequest(AgentRequest.builder().contextSpec(ContextSpec.builder()
                        .systemPrompt("当时的系统提示词").memory(List.of())
                        .context(List.of(UserMessageEntity.from("原问题"))).build()).build())
                .build()));

        ChatCommand resendCmd = new ChatCommand("", SESSION_ID, null, null, MESSAGE_ID,
                null, SubmitMode.AUTO, List.of(), List.of());
        ResendTargetResolver.ResendTarget resolved = resolver().resolve(resendCmd);
        assertEquals(List.of(schema), resolved.inputSchemas(), "原提问落库的 Schema 随重发目标一并取出");

        ChatInputRules rules = new ChatInputRules(200_000);
        RequestPreparer preparer = RequestPreparerTestSupport.builder()
                .sessionService(mockSessionService())
                .modelContextService(mockModelContextService())
                .settingsProvider(mockSettingsProvider())
                .modelService(mockModelService())
                .chatInputRules(rules)
                .sessionAttachments(store)
                .chatDocumentResolver(ChatDocumentResolverFixtures.resolver(
                        store, new DocumentExtractorRegistry(List.of()), rules))
                .build();

        RuntimeContext context = preparer.prepareForResend(resendCmd, resolved);

        assertEquals(List.of(schema), context.inputSchemas(),
                "重发落的 Schema 仍是原提问那份（attachmentId 直接复用，草稿标识早已清掉）");
        assertEquals(2, store.count(SESSION_ID), "复用已归档附件，不得为评论图再搬一次字节");
        assertEquals(2, imagesOf(context.pendingUserMessage()).size(), "主图 + 一张评论图照旧进模型通道");
        assertTrue(imagesOf(context.displayUserMessage()).isEmpty());
        assertTrue(context.userAttachments().isEmpty());
    }

    private static ChatInputSchema codeReview() {
        return new CodeReviewSchema("D:/Code/LingXi/src/ChatCommand.java",
                List.of(new CodeReviewSchema.Item(18, 18, List.of("public record ChatCommand("), "补上 inputSchemas")));
    }

    private List<Image> imagesOf(UserMessageEntity message) {
        return message.getContent().stream()
                .filter(content -> content instanceof ImageContent)
                .map(content -> ((ImageContent) content).getImage())
                .toList();
    }

    private ResendTargetResolver resolver() {
        return new ResendTargetResolver(messages, turns, executions);
    }

    private void stubTarget(Image... images) {
        when(messages.findUserMessage(MESSAGE_ID)).thenReturn(Result.success(
                new SessionMessageQueryService.UserMessageRead(SessionMessageVO.builder()
                        .id(MESSAGE_ID).turnId(TURN_ID).sessionId(SESSION_ID).type("USER").build(),
                        List.of(images))));
        when(turns.findByIds(List.of(TURN_ID))).thenReturn(Map.of(TURN_ID,
                ChatTurn.builder().id(TURN_ID).sessionId(SESSION_ID).executionId(EXECUTION_ID).build()));
        when(executions.findById(String.valueOf(EXECUTION_ID))).thenReturn(Optional.of(Execution.builder()
                .id(String.valueOf(EXECUTION_ID))
                .agentRequest(AgentRequest.builder().contextSpec(ContextSpec.builder()
                        .systemPrompt("当时的系统提示词").memory(List.of())
                        .context(List.of(UserMessageEntity.from("原问题"))).build()).build())
                .build()));
    }

    private RequestPreparer preparer() {
        return RequestPreparerTestSupport.builder()
                .sessionService(mockSessionService())
                .modelContextService(mockModelContextService())
                .settingsProvider(mockSettingsProvider())
                .modelService(mockModelService())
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
                .permissionMode(AgentPermissionMode.FULL_ACCESS).modelId(MODEL_ID).teamSize(1).build()));
        return settings;
    }

    private ModelService mockModelService() {
        ModelService models = mock(ModelService.class);
        when(models.resolveRuntimeConfig(eq(MODEL_ID), any())).thenReturn(new RuntimeModel(
                TextModelConfig.builder().baseUrl("https://example.invalid").apiKey("k").modelName("m").build(), true));
        return models;
    }

    private static ChatCommand command(List<String> draftImageIds, List<String> urls) {
        return new ChatCommand("改写后的提问", SESSION_ID, null, null, MESSAGE_ID, null, SubmitMode.AUTO, draftImageIds, urls);
    }
}
