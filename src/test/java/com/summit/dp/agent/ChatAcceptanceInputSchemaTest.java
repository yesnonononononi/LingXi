package com.summit.dp.agent;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.execution.application.service.ExecutionLocator;
import com.summit.dp.execution.application.service.ExecutionQueryService;
import com.summit.dp.session.application.port.SessionAttachmentStore;
import com.summit.dp.session.application.port.SessionDraftImageStore;
import com.summit.dp.session.domain.model.CodeReviewSchema;
import com.summit.dp.session.domain.model.ImageReviewSchema;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.repo.SessionRepository;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.vo.ChatInputSchemaVO;
import com.summit.dp.shared.vo.CodeReviewSchemaVO;
import com.summit.dp.shared.vo.ImageReviewSchemaVO;
import com.summit.dp.shared.vo.SessionVO;
import com.summit.dp.turn.application.service.ChatTurnService;
import com.summit.dp.turn.domain.model.SubmitMode;
import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import com.summit.dp.workflow.application.chat.ChatAcceptanceScript;
import com.summit.dp.workflow.application.chat.ChatAcceptanceVO;
import com.summit.dp.workflow.application.chat.ChatCommand;
import com.summit.dp.workflow.application.chat.ChatDocumentResolverFixtures;
import com.summit.dp.workflow.application.chat.ChatInputRules;
import com.summit.dp.workflow.application.chat.ConversationRollbackService;
import com.summit.dp.workflow.application.chat.ConversationRollbackService.ResendAdmission;
import com.summit.dp.workflow.application.chat.ConversationRollbackService.RollbackResult;
import com.summit.dp.workflow.application.chat.ExecutionContext;
import com.summit.dp.workflow.application.chat.PreparedChatExecutor;
import com.summit.dp.workflow.application.chat.RequestPreparer;
import com.summit.dp.workflow.application.chat.ResendCommand;
import com.summit.dp.workflow.application.chat.ResendSnapshot;
import com.summit.dp.workflow.application.chat.ResendTargetResolver;
import com.summit.dp.workflow.application.chat.ResendTargetResolver.ResendTarget;
import com.summit.dp.workflow.application.chat.RuntimeContext;
import com.summit.dp.workflow.application.chat.RuntimeContextTestSupport;
import com.summit.dp.workflow.application.chat.SessionExecutionStopper;
import com.summit.dp.workflow.application.chat.impl.ChatServiceImpl;
import com.summit.dp.workflow.application.input.InputWakeupService;
import com.summit.dp.workflow.application.lifecycle.ExecutionLifecycleOrchestrator;
import com.summit.dp.workflow.application.lifecycle.RootAdmission;
import com.summit.dp.workflow.application.pending.PendingTaskAdmission;
import com.summit.dp.workflow.application.pending.PendingTaskDispatcher;
import com.summit.dp.workflow.application.pending.PendingTaskOrdering;
import com.summit.dp.workflow.application.pending.PendingTaskService;
import com.summit.dp.workflow.infrastructure.document.DocumentExtractorRegistry;
import com.summit.dp.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import com.summit.dp.workflow.infrastructure.stream.SseEventPublisher;
import com.summit.dp.workflow.pending.PendingTaskTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 受理回执的输入 Schema 契约（{@code ChatAcceptanceVO.userInputSchemas}）。
 *
 * <p>受理时草稿图目录会被整目录清掉，乐观气泡里指向 {@code draftImageId} 的预览图随即失效；
 * 回执必须带回<b>已归档</b>的 Schema（会话附件标识 + 读取地址），否则从发送成功到下一帧快照之间
 * 用户会看到一排裂图。</p>
 */
class ChatAcceptanceInputSchemaTest {

    private static final long ROOT_SESSION_ID = 500L;

    private final SseEventPublisher sseEventPublisher = mock(SseEventPublisher.class);
    private final RequestPreparer requestPreparer = mock(RequestPreparer.class);
    private final PreparedChatExecutor chatExecutor = mock(PreparedChatExecutor.class);
    private final SessionExecutionRegistry registry = new SessionExecutionRegistry();
    private final ExecutionQueryService executionQueryService = mock(ExecutionQueryService.class);
    private final ChatTurnService chatTurns = mock(ChatTurnService.class);
    private final SessionRepository sessions = mock(SessionRepository.class);
    private final ResendTargetResolver resendTargetResolver = mock(ResendTargetResolver.class);
    private final ConversationRollbackService conversationRollbackService = mock(ConversationRollbackService.class);
    private final PendingTaskTestSupport.InMemoryRepository pendingRows = new PendingTaskTestSupport.InMemoryRepository();
    private final PendingTaskTestSupport.RecordingEvents pendingEvents = new PendingTaskTestSupport.RecordingEvents();
    private final PendingTaskService pendingChats = new PendingTaskService(pendingRows,
            new ChatInputRules(200_000), mock(SessionDraftImageStore.class), new PendingTaskOrdering(pendingRows),
            pendingEvents,
            ChatDocumentResolverFixtures.resolver(mock(SessionAttachmentStore.class),
                    new DocumentExtractorRegistry(List.of()), new ChatInputRules(200_000)),
            mock(SessionAttachmentStore.class), sessions);
    private final PendingTaskDispatcher pendingDispatcher = new PendingTaskDispatcher(pendingChats,
            new PendingTaskAdmission(chatExecutor, pendingRows, registry, pendingEvents),
            requestPreparer, chatExecutor, registry, executionQueryService, sessions,
            new RootAdmission(registry, executionQueryService), chatTurns);

    private final ChatServiceImpl chatService = new ChatServiceImpl(
            sseEventPublisher, requestPreparer,
            mock(ExecutionLifecycleOrchestrator.class),
            sessions, registry,
            mock(ExecutionLocator.class), chatExecutor,
            mock(InputWakeupService.class),
            new ChatAcceptanceScript(requestPreparer, chatExecutor, registry),
            new RootAdmission(registry, executionQueryService), chatTurns,
            resendTargetResolver, conversationRollbackService,
            mock(SessionExecutionStopper.class),
            pendingChats, pendingDispatcher);

    @BeforeEach
    void sessionIsIdle() {
        when(executionQueryService.latestStatesBySession(any())).thenReturn(Map.of());
        when(chatTurns.findByCommandId(any())).thenReturn(Optional.empty());
        when(sessions.findById(ROOT_SESSION_ID)).thenReturn(Optional.of(
                Session.builder().id(ROOT_SESSION_ID).rootSessionId(0L).build()));
    }

    private static ChatCommand command(String input) {
        return new ChatCommand(input, ROOT_SESSION_ID, 7L, null, null, null, SubmitMode.AUTO, List.of(), List.of());
    }

    /** 重发请求：正文改写，附件一律不改动（{@code keepAttachmentIds} 缺省＝全保留）。 */
    private static ResendCommand resend(String input) {
        return new ResendCommand(8801L, ROOT_SESSION_ID, input, null, List.of());
    }

    private static RuntimeContext context(String executionId) {
        ExecutionContext executionContext = ExecutionContext.root(ROOT_SESSION_ID, executionId,
                null, 7L, AgentPermissionMode.FULL_ACCESS);
        return RuntimeContextTestSupport.beforeAdmission(executionContext, null, null,
                SessionVO.builder().id(ROOT_SESSION_ID).build(), List.of(), null, null,
                AgentPermissionMode.FULL_ACCESS, SubmitMode.AUTO, null);
    }

    private static ImageReviewSchema archivedImageReview() {
        return new ImageReviewSchema(new ImageReviewSchema.ImageRef(null, "a1b2c3", "panel.png"),
                List.of(new ImageReviewSchema.Item(new ImageReviewSchema.ImageRef(null, "d5e6f7", "crop.png"),
                        new ImageReviewSchema.NormalizedRect(0.1, 0.2, 0.3, 0.4), "图标缩小")));
    }

    private static CodeReviewSchema codeReview() {
        return new CodeReviewSchema("D:/Code/LingXi/src/ChatCommand.java",
                List.of(new CodeReviewSchema.Item(18, 18, List.of("public record ChatCommand("), "补上 inputSchemas")));
    }

    @Test
    @DisplayName("受理回执下发已归档 Schema：带会话附件标识与读取地址，而不是失效的草稿引用")
    void acceptanceCarriesArchivedSchemasWithAttachmentUrls() {
        ImageReviewSchema image = archivedImageReview();
        CodeReviewSchema code = codeReview();
        RuntimeContext prepared = RuntimeContextTestSupport.withCommitArtifacts(
                context("101"), List.of(), List.of(image, code));
        when(requestPreparer.prepare(any(ChatCommand.class), anyString())).thenAnswer(call -> prepared);
        when(chatExecutor.admit(any(RuntimeContext.class), any())).thenReturn(prepared.withTurnId(9001L));

        ChatAcceptanceVO receipt = chatService.acceptCommand(command("帮我改这两处")).getData();

        List<ChatInputSchemaVO> schemas = receipt.getUserInputSchemas();
        assertNotNull(schemas, "回执必须带 Schema 列表（无 Schema 时为空列表）");
        assertEquals(2, schemas.size());
        ImageReviewSchemaVO imageVO = assertInstanceOf(ImageReviewSchemaVO.class, schemas.getFirst());
        assertEquals("a1b2c3", imageVO.primaryImage().attachmentId(), "回执里必须是归档后的会话附件标识");
        assertEquals("/session/" + ROOT_SESSION_ID + "/attachments/a1b2c3", imageVO.primaryImage().url());
        assertEquals("/session/" + ROOT_SESSION_ID + "/attachments/d5e6f7",
                imageVO.items().getFirst().cropImage().url());
        CodeReviewSchemaVO codeVO = assertInstanceOf(CodeReviewSchemaVO.class, schemas.getLast());
        assertEquals("ChatCommand.java", codeVO.fileName());
        assertEquals("D:/Code/LingXi/src/ChatCommand.java", codeVO.filePath());

        // 回执与落库用户消息是同一批：受理事务写进消息的就是这份 Schema，下一帧快照 / 历史读回同一批附件标识。
        ArgumentCaptor<RuntimeContext> admitted = ArgumentCaptor.forClass(RuntimeContext.class);
        verify(chatExecutor).admit(admitted.capture(), anyString());
        assertEquals(List.of(image, code), admitted.getValue().inputSchemas());
        assertEquals(ChatInputSchemaVO.fromList(admitted.getValue().inputSchemas(), ROOT_SESSION_ID),
                receipt.getUserInputSchemas());
    }

    @Test
    @DisplayName("普通文本受理回执带空列表，不留 null")
    void plainTextAcceptanceCarriesEmptySchemaList() {
        RuntimeContext prepared = context("101");
        when(requestPreparer.prepare(any(ChatCommand.class), anyString())).thenAnswer(call -> prepared);
        when(chatExecutor.admit(any(RuntimeContext.class), any())).thenReturn(prepared.withTurnId(9002L));

        ChatAcceptanceVO receipt = chatService.acceptCommand(command("你好")).getData();

        assertNotNull(receipt.getUserInputSchemas(), "无 Schema 也必须是空列表，不能是 null");
        assertTrue(receipt.getUserInputSchemas().isEmpty());
    }

    @Test
    @DisplayName("重发回执与受理回执同形态：带已归档 Schema 的会话附件标识与读取地址")
    void resendCarriesArchivedSchemasWithAttachmentUrls() {
        ImageReviewSchema image = archivedImageReview();
        CodeReviewSchema code = codeReview();
        ResendTarget target = new ResendTarget(8801L, List.of(), new ResendSnapshot("系统提示词", List.of()),
                List.of(), List.of(), List.of(image, code));
        when(resendTargetResolver.resolve(any(ResendCommand.class))).thenReturn(target);
        RuntimeContext prepared = RuntimeContextTestSupport.withCommitArtifacts(
                context("201"), List.of(), List.of(image, code));
        when(requestPreparer.prepareForResend(any(ResendCommand.class), any(ResendTarget.class)))
                .thenReturn(new RequestPreparer.PreparedResend(prepared, List.of()));
        RuntimeContext admitted = prepared.withTurnId(9101L);
        when(conversationRollbackService.rollbackAndAdmit(any(RuntimeContext.class), any(ResendTarget.class)))
                .thenReturn(new ResendAdmission(admitted,
                        new RollbackResult(5L, Set.of("8801"), Set.of("77"))));

        ChatAcceptanceVO receipt = chatService.resend(resend("帮我改这两处")).getData();

        List<ChatInputSchemaVO> schemas = receipt.getUserInputSchemas();
        assertNotNull(schemas, "重发回执必须带 Schema 列表（无 Schema 时为空列表）");
        assertEquals(2, schemas.size());
        ImageReviewSchemaVO imageVO = assertInstanceOf(ImageReviewSchemaVO.class, schemas.getFirst());
        assertEquals("a1b2c3", imageVO.primaryImage().attachmentId(), "回执里必须是归档后的会话附件标识");
        assertEquals("/session/" + ROOT_SESSION_ID + "/attachments/a1b2c3", imageVO.primaryImage().url());
        assertEquals("/session/" + ROOT_SESSION_ID + "/attachments/d5e6f7",
                imageVO.items().getFirst().cropImage().url());
        CodeReviewSchemaVO codeVO = assertInstanceOf(CodeReviewSchemaVO.class, schemas.getLast());
        assertEquals("ChatCommand.java", codeVO.fileName());
        assertEquals(ChatInputSchemaVO.fromList(admitted.inputSchemas(), ROOT_SESSION_ID),
                receipt.getUserInputSchemas(), "与受理回执同一份转换：字段名与形态不得分叉");
    }

    @Test
    @DisplayName("重发受理没走成时回收本次新落盘的附件字节，不留无主文件")
    void failedResendRecyclesNewlyStoredAttachments() {
        ImageReviewSchema image = archivedImageReview();
        ResendTarget target = new ResendTarget(8801L, List.of(), new ResendSnapshot("系统提示词", List.of()),
                List.of(), List.of(), List.of(image));
        when(resendTargetResolver.resolve(any(ResendCommand.class))).thenReturn(target);
        RuntimeContext prepared = RuntimeContextTestSupport.withCommitArtifacts(
                context("202"), List.of(), List.of(image));
        when(requestPreparer.prepareForResend(any(ResendCommand.class), any(ResendTarget.class)))
                .thenReturn(new RequestPreparer.PreparedResend(prepared, List.of("new-attachment")));
        when(conversationRollbackService.rollbackAndAdmit(any(RuntimeContext.class), any(ResendTarget.class)))
                .thenThrow(new ClientException("模拟执行登记失败"));

        assertThrows(ClientException.class, () -> chatService.resend(resend("改写后的提问")));

        verify(requestPreparer).discardAttachments(ROOT_SESSION_ID, List.of("new-attachment"));
    }

    @Test
    @DisplayName("忙时入队：回执只给队列身份，Schema 空列表（排队态由快照 entry.inputSchemas 下发）")
    void queuedAcceptanceLeavesSchemaListEmpty() {
        registry.beginRoot(ROOT_SESSION_ID, "old");

        ChatAcceptanceVO receipt = chatService.acceptCommand(command("排队里带评论")).getData();

        assertNotNull(receipt.getPendingId(), "会话在跑时请求必须入队");
        assertNotNull(receipt.getUserInputSchemas());
        assertTrue(receipt.getUserInputSchemas().isEmpty(),
                "入队路径此刻拿不到归档 Schema：快照 entry.inputSchemas 才是排队态的权威来源");
        verify(chatExecutor, org.mockito.Mockito.never()).admit(any(RuntimeContext.class), any());
    }
}
