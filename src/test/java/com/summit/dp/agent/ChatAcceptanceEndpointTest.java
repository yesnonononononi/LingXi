package com.summit.dp.agent;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.execution.application.service.ExecutionLocator;
import com.summit.dp.execution.application.service.ExecutionQueryService;
import com.summit.dp.execution.domain.model.ExecutionStatus;
import com.summit.dp.session.application.port.SessionAttachmentStore;
import com.summit.dp.session.application.port.SessionDraftImageStore;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.repo.SessionRepository;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.vo.SessionVO;
import com.summit.dp.turn.application.service.ChatTurnService;
import com.summit.dp.turn.domain.model.ChatTurn;
import com.summit.dp.turn.domain.model.SubmitMode;
import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import com.summit.dp.workflow.application.chat.*;
import com.summit.dp.workflow.application.chat.impl.ChatServiceImpl;
import com.summit.dp.workflow.infrastructure.document.DocumentExtractorRegistry;
import com.summit.dp.workflow.application.input.InputWakeupService;
import com.summit.dp.workflow.application.lifecycle.AdmissionBlocker;
import com.summit.dp.workflow.application.lifecycle.ExecutionLifecycleOrchestrator;
import com.summit.dp.workflow.application.lifecycle.RootAdmission;
import com.summit.dp.workflow.application.pending.*;
import com.summit.dp.workflow.infrastructure.lifecycle.ExecutionCoordination;
import com.summit.dp.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import com.summit.dp.workflow.infrastructure.stream.SseEventPublisher;
import com.summit.dp.workflow.pending.PendingTaskTestSupport;
import com.summit.dp.workflow.application.chat.ChatDocumentResolverFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

/**
 * 受理端点的契约（会话级单流改造 v1）。
 *
 * <p>受理与建流是两件事：受理只保证请求线程内同事务落库并立刻返回
 * {@code {sessionId, turnId}}，模型调用随后异步进行，实时事件改由会话级订阅承载。
 * 这里钉住三件事：<b>顺序</b>（先取资格、再落库、最后异步执行）、<b>不建流</b>、
 * 以及<b>提交失败必须释放运行资格</b>（否则会话被锁死，用户再也发不出下一条）。</p>
 *
 * <p>运行资格用真实的 {@link SessionExecutionRegistry}：只有真的释放了，失败的下一轮才能
 * 重新 {@code beginRoot}；用 mock 则「释放没做」也会通过，抓不住回归。</p>
 */
class ChatAcceptanceEndpointTest {

    private static final long ROOT_SESSION_ID = 500L;

    private final SseEventPublisher sseEventPublisher = mock(SseEventPublisher.class);
    private final RequestPreparer requestPreparer = mock(RequestPreparer.class);
    private final PreparedChatExecutor chatExecutor = mock(PreparedChatExecutor.class);
    private final SessionExecutionRegistry registry = new SessionExecutionRegistry();
    private final ExecutionQueryService executionQueryService = mock(ExecutionQueryService.class);
    /** 幂等判重读轮次表：默认「没受理过」，个别用例再单独 stub。 */
    private final ChatTurnService chatTurns = mock(ChatTurnService.class);
    private final SessionRepository sessions = mock(SessionRepository.class);
    private final PendingTaskTestSupport.InMemoryRepository pendingRows = new PendingTaskTestSupport.InMemoryRepository();
    private final PendingTaskTestSupport.InMemoryAttachmentStore pendingFiles = new PendingTaskTestSupport.InMemoryAttachmentStore();
    private final PendingTaskTestSupport.RecordingEvents pendingEvents = new PendingTaskTestSupport.RecordingEvents();
    private final PendingTaskService pendingChats = new PendingTaskService(pendingRows, pendingFiles,
            new ChatInputRules(200_000), mock(SessionDraftImageStore.class), new PendingTaskOrdering(pendingRows), pendingEvents,
            ChatDocumentResolverFixtures.resolver(mock(SessionAttachmentStore.class),
                    new DocumentExtractorRegistry(List.of()), new ChatInputRules(200_000)),
            mock(SessionAttachmentStore.class));
    private final PendingTaskDispatcher pendingDispatcher = new PendingTaskDispatcher(pendingChats, pendingFiles,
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
            mock(ResendTargetResolver.class), mock(ConversationRollbackService.class), mock(SessionExecutionStopper.class),
            pendingChats, pendingDispatcher);

    @BeforeEach
    void sessionIsIdle() {
        // ensureSessionTreeIsIdle 读的是「会话下有无未终结执行」；返回空表即视为空闲。
        when(executionQueryService.latestStatesBySession(any())).thenReturn(Map.of());
        when(chatTurns.findByCommandId(any())).thenReturn(Optional.empty());
        when(sessions.findById(ROOT_SESSION_ID)).thenReturn(Optional.of(
                Session.builder().id(ROOT_SESSION_ID).rootSessionId(0L).build()));
    }

    private static ChatCommand command() {
        return command("你好");
    }

    private static ChatCommand command(String input) {
        return new ChatCommand(input, ROOT_SESSION_ID, 7L, null, null, null, SubmitMode.AUTO, List.of(), List.of());
    }

    private static RuntimeContext context(String executionId) {
        ExecutionContext executionContext = ExecutionContext.root(ROOT_SESSION_ID, executionId,
                null, 7L, AgentPermissionMode.FULL_ACCESS);
        return RuntimeContextTestSupport.beforeAdmission(executionContext, null, null,
                SessionVO.builder().id(ROOT_SESSION_ID).build(), List.of(), null, null,
                AgentPermissionMode.FULL_ACCESS, SubmitMode.AUTO, null);
    }

    @Test
    @DisplayName("受理成功：返回持久化身份，顺序为 取资格 → 受理（轮次+消息+执行行）→ 异步执行，且不建任何流")
    void acceptReturnsIdentityAndNeverBuildsStream() {
        // 受理入口预先占位并把自己生成的执行标识交给解析：解析必须沿用它，
        // 否则受理失败时补偿释放的是另一个槽位，会话被单飞永久锁死。
        when(requestPreparer.prepare(any(ChatCommand.class), anyString()))
                .thenAnswer(call -> context(call.getArgument(1)));
        when(chatExecutor.admit(any(RuntimeContext.class), any()))
                .thenAnswer(call -> ((RuntimeContext) call.getArgument(0)).withTurnId(9001L));

        Result<ChatAcceptanceVO> result = chatService.acceptCommand(command());

        assertEquals(1, result.getCode());
        ChatAcceptanceVO data = result.getData();
        assertNotNull(data);
        assertEquals(ROOT_SESSION_ID, data.getSessionId(), "返回的必须是持久化的会话雪花 ID");
        assertEquals(9001L, data.getTurnId(), "返回的 turnId 必须与落库轮次一致");

        // 受理发生在请求线程：交给执行的上下文已经带上落库返回的 turnId，无需异步等待。
        ArgumentCaptor<RuntimeContext> accepted = ArgumentCaptor.forClass(RuntimeContext.class);
        verify(chatExecutor).submitAsync(accepted.capture());
        assertEquals(9001L, accepted.getValue().turnId(), "交给异步执行的上下文必须带上已落库的 turnId");

        // 顺序不可反：单飞校验先于受理（否则并发被拒时留下孤行），受理先于异步执行。
        InOrder order = inOrder(chatExecutor);
        order.verify(chatExecutor).admit(any(RuntimeContext.class), any());
        order.verify(chatExecutor).submitAsync(any(RuntimeContext.class));

        // 占位用的执行标识与受理幂等键都必须非空：前者为空会让停止链路对着空身份取消，
        // 后者为空会把所有请求压成同一个判重键（重试永远命中第一条）。
        ArgumentCaptor<String> executionId = ArgumentCaptor.forClass(String.class);
        verify(requestPreparer).prepare(any(ChatCommand.class), executionId.capture());
        assertFalse(executionId.getValue().isBlank(), "受理前必须生成非空的执行标识去占位");
        ArgumentCaptor<String> commandId = ArgumentCaptor.forClass(String.class);
        verify(chatExecutor).admit(any(RuntimeContext.class), commandId.capture());
        assertFalse(commandId.getValue().isBlank(), "调用方没给幂等键时必须现生成一个");
        assertTrue(registry.isRootRunning(ROOT_SESSION_ID), "受理路径必须在解析之前就占住运行资格");

        // 受理入口不建 emitter、不订阅：实时事件已由会话级订阅承载。
        verify(sseEventPublisher, never()).connect(anyLong());
    }

    @Test
    @DisplayName("幂等回放：同一命令重试直接返回原轮次，不再解析、不再受理")
    void repeatedCommandReplaysOriginalTurnWithoutAcceptingAgain() {
        ChatCommand repeated = new ChatCommand("你好", ROOT_SESSION_ID, 7L, null, null, null, SubmitMode.AUTO,
                List.of(), List.of(), "cmd-replay-1");
        when(chatTurns.findByCommandId("cmd-replay-1"))
                .thenReturn(Optional.of(ChatTurn.builder().id(9101L).sessionId(ROOT_SESSION_ID).build()));

        ChatAcceptanceVO replayed = chatService.acceptCommand(repeated).getData();

        assertEquals(9101L, replayed.getTurnId(), "重试必须拿到原来那条轮次");
        assertNull(replayed.getPendingId());
        // 判重命中就不该再走一遍解析与受理：否则第二条用户消息照样会落库。
        verifyNoInteractions(requestPreparer, chatExecutor);
    }

    @Test
    @DisplayName("解析窗口里到达的停止：本轮不落库，回执如实说「已停止」")
    void stopDuringPreparationAbandonsTheRound() {
        // 模拟用户点停止：闸门内已占位、解析还在跑，此时 stop 只会把这一轮的槽位标成取消。
        when(requestPreparer.prepare(any(ChatCommand.class), anyString())).thenAnswer(call -> {
            registry.cancelRoot(ROOT_SESSION_ID);
            return context(call.getArgument(1));
        });

        ChatAcceptanceVO receipt = chatService.acceptCommand(command()).getData();

        assertTrue(receipt.isStopped(), "解析期间被停止的一轮必须如实回「已停止」");
        assertNull(receipt.getTurnId(), "没落库就没有轮次 ID");
        assertNull(receipt.getPendingId(), "停止不是排队");
        verify(chatExecutor, never()).admit(any(RuntimeContext.class), any());
        verify(chatExecutor, never()).submitAsync(any());
        assertFalse(registry.isRootRunning(ROOT_SESSION_ID), "放弃的这一轮必须把占位还回去");
    }

    @Test
    @DisplayName("解析失败：已占的运行资格必须当场释放，不能把会话永久锁在「执行中」")
    void prepareFailureReleasesRunToken() {
        when(requestPreparer.prepare(any(ChatCommand.class), anyString()))
                .thenThrow(new IllegalStateException("context build failed"));

        assertThrows(IllegalStateException.class, () -> chatService.acceptCommand(command()));

        assertFalse(registry.isRootRunning(ROOT_SESSION_ID), "解析失败后会话必须还能再发下一条");
        verify(chatExecutor, never()).admit(any(RuntimeContext.class), any());
    }

    @Test
    @DisplayName("立即执行入口忙时直接报错（与受理入口共用判据，但这里不排队）")
    void chatRejectsWhenSessionIsRunning() {
        when(requestPreparer.prepare(any(ChatCommand.class))).thenReturn(context("101"));
        registry.beginRoot(ROOT_SESSION_ID, "old");

        ClientException failure = assertThrows(ClientException.class, () -> chatService.chat(command()));
        assertEquals(AdmissionBlocker.RUNNING.reason(), failure.getMessage());
    }

    @Test
    @DisplayName("立即执行入口在队列未清空时拒绝：新消息只能排队，不能插队")
    void chatRejectsWhenQueueStillHasPendingCommands() {
        when(requestPreparer.prepare(any(ChatCommand.class))).thenReturn(context("101"));
        registry.beginRoot(ROOT_SESSION_ID, "old");
        assertNotNull(chatService.acceptCommand(command()).getData().getPendingId(), "忙时应入队");
        registry.finishRoot(ROOT_SESSION_ID, "old");

        ClientException failure = assertThrows(ClientException.class, () -> chatService.chat(command()));
        assertEquals(AdmissionBlocker.QUEUED.reason(), failure.getMessage());
    }

    @Test
    @DisplayName("子会话不能往自己的名义下排队")
    void subSessionCannotQueueItsOwnCommand() {
        when(sessions.findById(ROOT_SESSION_ID)).thenReturn(Optional.of(
                Session.builder().id(ROOT_SESSION_ID).rootSessionId(400L).build()));
        registry.beginRoot(ROOT_SESSION_ID, "old");

        ClientException failure = assertThrows(ClientException.class,
                () -> chatService.acceptCommand(command()));
        assertEquals("请在根会话中管理待发送消息", failure.getMessage());
    }

    @Test
    void newSessionUsesThePreparedIdentityWhenTheRequestUsesTheZeroSentinel() {
        ChatCommand command = new ChatCommand("新会话", 0L, 7L, null, null, null, SubmitMode.AUTO, List.of(), List.of());
        RuntimeContext context = context("101");
        when(requestPreparer.prepare(command)).thenReturn(context);
        when(chatExecutor.admit(any(RuntimeContext.class), any())).thenReturn(context.withTurnId(901L));

        assertEquals(ROOT_SESSION_ID, chatService.acceptCommand(command).getData().getSessionId());
        assertTrue(registry.isRootRunning(ROOT_SESSION_ID));
        assertFalse(registry.isRootRunning(0L));
    }

    @Test
    @DisplayName("受理失败：返回错误且运行资格已释放 —— 紧接着的第二次受理能成功")
    void commitFailureReleasesRunTokenSoNextAcceptanceSucceeds() {
        // 解析必须沿用受理入口预占的执行标识，否则失败补偿释放的是别的槽位。
        when(requestPreparer.prepare(any(ChatCommand.class), anyString()))
                .thenAnswer(call -> context(call.getArgument(1)));
        when(chatExecutor.admit(any(RuntimeContext.class), any()))
                .thenThrow(new IllegalStateException("db down"))
                .thenAnswer(call -> ((RuntimeContext) call.getArgument(0)).withTurnId(9002L));

        assertThrows(IllegalStateException.class, () -> chatService.acceptCommand(command()));
        verify(chatExecutor, never()).submitAsync(any());

        // 若受理失败时没释放运行资格，这一次 beginRoot 会抛「该会话正在执行中」。
        Result<ChatAcceptanceVO> result = assertDoesNotThrow(() -> chatService.acceptCommand(command()));
        assertEquals(9002L, result.getData().getTurnId(), "释放资格后才能受理的第二次必须拿到新轮次 ID");
    }

    @Test
    void queuesInServerOrderAndClaimsOnlyOneAfterTheRootSettles() {
        ChatCommand first = command("第一条");
        ChatCommand second = command("第二条");
        ChatCommand third = command("第三条");
        registry.beginRoot(ROOT_SESSION_ID, "old");
        ChatAcceptanceVO firstReceipt = chatService.acceptCommand(first).getData();
        ChatAcceptanceVO secondReceipt = chatService.acceptCommand(second).getData();
        assertNull(firstReceipt.getTurnId());
        assertNotEquals(firstReceipt.getPendingId(), secondReceipt.getPendingId());
        pendingDispatcher.relay(ROOT_SESSION_ID);
        verifyNoInteractions(requestPreparer, chatExecutor);

        registry.finishRoot(ROOT_SESSION_ID, "old");
        when(executionQueryService.latestStatesBySession(any()))
                .thenReturn(Map.of(ROOT_SESSION_ID, List.of(ExecutionStatus.SUSPENDED)));
        pendingDispatcher.relay(ROOT_SESSION_ID);
        verifyNoInteractions(requestPreparer, chatExecutor);

        when(executionQueryService.latestStatesBySession(any()))
                .thenReturn(Map.of(ROOT_SESSION_ID, List.of(ExecutionStatus.COMPLETED)));
        ChatAcceptanceVO thirdReceipt = chatService.acceptCommand(third).getData();
        assertNull(thirdReceipt.getTurnId());
        RuntimeContext firstContext = context("101");
        RuntimeContext secondContext = context("102");
        when(requestPreparer.prepare(any(ChatCommand.class))).thenReturn(firstContext, secondContext);
        when(chatExecutor.admit(firstContext)).thenReturn(firstContext.withTurnId(901L));
        when(chatExecutor.admit(secondContext)).thenReturn(secondContext.withTurnId(902L));
        pendingDispatcher.relay(ROOT_SESSION_ID);
        pendingDispatcher.relay(ROOT_SESSION_ID);
        // 同一会话只许一条在跑：第二次通知不能把第二条也领走。
        ArgumentCaptor<ChatCommand> onlyFirst = ArgumentCaptor.forClass(ChatCommand.class);
        verify(requestPreparer, times(1)).prepare(onlyFirst.capture());
        assertEquals("第一条", onlyFirst.getValue().input(), "派发必须按 id 升序先发最早那条");
        registry.finishRoot(ROOT_SESSION_ID, "101");
        pendingDispatcher.relay(ROOT_SESSION_ID);

        InOrder order = inOrder(chatExecutor);
        order.verify(chatExecutor).submitAsync(firstContext.withTurnId(901L));
        order.verify(chatExecutor).submitAsync(secondContext.withTurnId(902L));
        assertEquals(List.of(thirdReceipt.getPendingId()), pendingChats.snapshot(ROOT_SESSION_ID).entries()
                .stream().map(PendingTaskSnapshot.Entry::id).toList());
    }

    @Test
    void terminalDuringResumeStillQueuesUntilContextWriteEnds() throws InterruptedException {
        CountDownLatch writingContext = new CountDownLatch(1);
        CountDownLatch allowWriteToFinish = new CountDownLatch(1);
        Thread resume = Thread.startVirtualThread(() -> ExecutionCoordination.resumeSession(ROOT_SESSION_ID, () -> {
            writingContext.countDown();
            try {
                allowWriteToFinish.await();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }));
        try {
            assertTrue(writingContext.await(5, TimeUnit.SECONDS));
            when(executionQueryService.latestStatesBySession(any()))
                    .thenReturn(Map.of(ROOT_SESSION_ID, List.of(ExecutionStatus.COMPLETED)));
            assertNotNull(chatService.acceptCommand(command()).getData().getPendingId());
            verifyNoInteractions(requestPreparer, chatExecutor);
        } finally {
            allowWriteToFinish.countDown();
            resume.join();
        }
        RuntimeContext context = context("101");
        when(requestPreparer.prepare(any(ChatCommand.class))).thenReturn(context);
        when(chatExecutor.admit(context)).thenReturn(context.withTurnId(901L));
        pendingDispatcher.relay(ROOT_SESSION_ID);
        verify(chatExecutor).submitAsync(context.withTurnId(901L));
    }

    @Test
    void failedAdmissionPreservesTheHeadAndExplicitResumeAllowsRetry() {
        registry.beginRoot(ROOT_SESSION_ID, "old");
        String pendingId = chatService.acceptCommand(command()).getData().getPendingId();
        registry.finishRoot(ROOT_SESSION_ID, "old");
        RuntimeContext context = context("101");
        when(requestPreparer.prepare(any(ChatCommand.class))).thenReturn(context);
        when(chatExecutor.admit(context)).thenThrow(new IllegalStateException("db down"))
                .thenReturn(context.withTurnId(901L));

        pendingDispatcher.relay(ROOT_SESSION_ID);
        pendingDispatcher.relay(ROOT_SESSION_ID);
        assertTrue(chatService.pendingCommands(ROOT_SESSION_ID).paused());
        assertEquals(pendingId, chatService.pendingCommands(ROOT_SESSION_ID).entries().getFirst().id());
        verify(chatExecutor, never()).submitAsync(any());

        chatService.resumePendingCommands(ROOT_SESSION_ID);
        pendingDispatcher.relay(ROOT_SESSION_ID);
        verify(chatExecutor).submitAsync(context.withTurnId(901L));
        assertTrue(chatService.pendingCommands(ROOT_SESSION_ID).entries().isEmpty());
    }
}
