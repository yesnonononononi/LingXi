package com.summit.dp.workflow.pending;

import com.summit.dp.execution.application.service.ExecutionQueryService;
import com.summit.dp.session.InMemorySessionAttachmentStore;
import com.summit.dp.session.InMemorySessionDraftImageStore;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.repo.SessionRepository;
import com.summit.dp.shared.vo.SessionVO;
import com.summit.dp.turn.application.service.ChatTurnService;
import com.summit.dp.turn.domain.model.SubmitMode;
import com.summit.dp.user_configs.application.policy.AgentPermissionMode;
import com.summit.dp.workflow.application.chat.*;
import com.summit.dp.workflow.application.lifecycle.RootAdmission;
import com.summit.dp.workflow.application.pending.*;
import com.summit.dp.workflow.infrastructure.document.DocumentExtractorRegistry;
import com.summit.dp.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * 接力派发：统一从会话附件体系传递图片与文档引用，且行没删掉就不许当它发过了。
 */
class PendingTaskDispatcherTest {

    private static final long SESSION = 900L;

    private final RequestPreparer requestPreparer = mock(RequestPreparer.class);
    private final PreparedChatExecutor chatExecutor = mock(PreparedChatExecutor.class);
    private final SessionExecutionRegistry registry = new SessionExecutionRegistry();
    private final ExecutionQueryService executionStates = mock(ExecutionQueryService.class);
    private final SessionRepository sessions = mock(SessionRepository.class);
    private final ChatTurnService turns = mock(ChatTurnService.class);
    private final PendingTaskTestSupport.InMemoryRepository rows = new PendingTaskTestSupport.InMemoryRepository();
    private final InMemorySessionDraftImageStore drafts = new InMemorySessionDraftImageStore();
    private final InMemorySessionAttachmentStore files = new InMemorySessionAttachmentStore();
    private final PendingTaskTestSupport.RecordingEvents events = new PendingTaskTestSupport.RecordingEvents();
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

    private static ChatCommand command(String input, String... draftImageIds) {
        return new ChatCommand(input, SESSION, 7L, "/ws-3", null, 9L, SubmitMode.AUTO,
                List.of(draftImageIds), List.of());
    }

    private String image(String name, byte[] data) {
        return drafts.put(SESSION, name, data);
    }

    private static RuntimeContext context(String executionId) {
        ExecutionContext executionContext = ExecutionContext.root(SESSION, executionId,
                null, 7L, AgentPermissionMode.FULL_ACCESS);
        return RuntimeContextTestSupport.beforeAdmission(executionContext, null, null,
                SessionVO.builder().id(SESSION).build(), List.of(), null, null,
                AgentPermissionMode.FULL_ACCESS, SubmitMode.AUTO, null);
    }

    @Test
    void dispatchForwardsUnifiedAttachmentIdsAndRetainsSessionFiles() {
        byte[] data = {1, 2, 3, 4};
        service.enqueue(SESSION, command("这两张图有什么区别", image("a.png", data)));
        String storedId = rows.findBySession(SESSION).getFirst().getAttachments().getFirst().id();
        RuntimeContext prepared = context("e1");
        when(requestPreparer.prepare(any(ChatCommand.class))).thenReturn(prepared);
        when(chatExecutor.admit(prepared)).thenReturn(prepared.withTurnId(7L));

        dispatcher.relay(SESSION);

        ArgumentCaptor<ChatCommand> dispatched = ArgumentCaptor.forClass(ChatCommand.class);
        verify(requestPreparer).prepare(dispatched.capture());
        assertEquals(List.of(storedId), dispatched.getValue().attachmentIds(),
                "派发必须经统一附件标识传递图片与文件引用，不再通过内存字节搬运");

        verify(chatExecutor).submitAsync(prepared.withTurnId(7L));
        assertFalse(service.hasPending(SESSION), "受理成功后再查，任务行必须已经不在了");
        assertTrue(files.has(SESSION, storedId), "派发落库后图片文件由会话消息附件继续持有，不能删掉");
        assertEquals(List.of(SESSION, SESSION),
                events.queueChanges().stream().map(PendingQueueChanged::sessionId).toList(),
                "派发消费掉队头后必须通知界面回查");
    }

    @Test
    void doesNotDispatchWhileTheSessionStillRuns() {
        service.enqueue(SESSION, command("排队"));
        registry.beginRoot(SESSION, "e0");

        dispatcher.relay(SESSION);

        verifyNoInteractions(requestPreparer, chatExecutor);
    }

    @Test
    void legacyPendingRowWaitsForUserInsteadOfAutoDispatching() {
        service.enqueue(SESSION, command("上次进程崩溃前没发出去"));

        PendingTaskDispatcher starter = mock(PendingTaskDispatcher.class);
        new PendingTaskBootSweeper(rows, starter).markLegacyTasks();
        dispatcher.relay(SESSION);

        verify(starter).start();

        verifyNoInteractions(requestPreparer, chatExecutor);
        PendingTaskSnapshot snapshot = service.snapshot(SESSION);
        assertEquals(1, snapshot.entries().size());
        assertEquals("AWAITING_CONFIRM", snapshot.entries().getFirst().status(),
                "崩溃遗留必须落成待确认：上下文可能已经变了，不能替用户决定往下跑");
        assertFalse(snapshot.entries().getFirst().dispatching());
    }

    @Test
    void rowDeleteFailureDoesNotSubmitTheTurn() {
        service.enqueue(SESSION, command("只发一次"));
        rows.failOnDelete();
        RuntimeContext prepared = context("e1");
        when(requestPreparer.prepare(any(ChatCommand.class))).thenReturn(prepared);
        when(chatExecutor.admit(prepared)).thenReturn(prepared.withTurnId(7L));

        dispatcher.relay(SESSION);

        verify(chatExecutor, never()).submitAsync(any());
        PendingTaskSnapshot snapshot = service.snapshot(SESSION);
        assertEquals(1, snapshot.entries().size(), "行没删掉就不能当它已经发过了");
        assertEquals("PAUSED", snapshot.entries().getFirst().status());
        assertTrue(snapshot.paused());
        assertEquals(List.of(SESSION, SESSION),
                events.queueChanges().stream().map(PendingQueueChanged::sessionId).toList(),
                "只有「入队 + 受理失败」两条通知：删行没成功就不该发消费通知，界面也不能少一条");
    }
}
