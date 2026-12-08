package com.summit.dp.workflow.application.turn;

import com.summit.core.agent.ExecutionState;
import com.summit.dp.session.application.port.SessionAttachmentStore;
import com.summit.dp.session.application.port.SessionDraftImageStore;
import com.summit.dp.shared.support.ObjectProviderStub;
import com.summit.dp.turn.domain.model.SubmitMode;
import com.summit.dp.workflow.application.chat.ChatCommand;
import com.summit.dp.workflow.application.chat.ChatDocumentResolver;
import com.summit.dp.workflow.application.chat.ChatInputRules;
import com.summit.dp.workflow.infrastructure.document.DocumentExtractorRegistry;
import com.summit.dp.workflow.application.pending.PendingTaskDispatcher;
import com.summit.dp.workflow.application.pending.PendingTaskOrdering;
import com.summit.dp.workflow.application.pending.PendingTaskService;
import com.summit.dp.workflow.pending.PendingTaskTestSupport;
import com.summit.dp.workflow.application.chat.ChatDocumentResolverFixtures;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

/**
 * 轮次后置处理里「待发送队列」的那一半：失败先把队头停下来，其余交给派发器判定。
 *
 * <p>两条路都不能只看注释 —— 失败后照常派发、成功后不派发都不会抛异常，
 * 只会表现成「用户还没看失败原因，下一条已经发出去了」或「排队消息永远不发」。</p>
 */
class PendingTurnPostEndListenerTest {

    private static final long ROOT = 900L;
    private static final long CHILD = 901L;
    private static final String EXECUTION_ID = "2109000000000000001";

    private final PendingTaskTestSupport.InMemoryRepository rows = new PendingTaskTestSupport.InMemoryRepository();
    private final PendingTaskTestSupport.InMemoryAttachmentStore files = new PendingTaskTestSupport.InMemoryAttachmentStore();
    private final PendingTaskService pendingTasks = new PendingTaskService(rows, files,
            new ChatInputRules(200_000), mock(SessionDraftImageStore.class),
            new PendingTaskOrdering(rows), new PendingTaskTestSupport.RecordingEvents(),
            ChatDocumentResolverFixtures.resolver(mock(SessionAttachmentStore.class),
                    new DocumentExtractorRegistry(List.of()), new ChatInputRules(200_000)),
            mock(SessionAttachmentStore.class));
    private final PendingTaskDispatcher dispatcher = mock(PendingTaskDispatcher.class);
    private final PendingTurnPostEndListener listener =
            new PendingTurnPostEndListener(ObjectProviderStub.<PendingTaskDispatcher>of(List.of(dispatcher)), pendingTasks);

    private void enqueue(String input) {
        pendingTasks.enqueue(ROOT, new ChatCommand(input, ROOT, 7L, 3L, null, 9L, SubmitMode.AUTO, List.of(), List.of()));
    }

    private static TurnPostEndContext context(long sessionId, ExecutionState state, String failure) {
        return new TurnPostEndContext(sessionId, ROOT, EXECUTION_ID, state, failure);
    }

    @Test
    void completedTurnRelaysTheNextQueuedMessage() {
        enqueue("排队的一条");

        listener.onTurnEnded(context(ROOT, ExecutionState.COMPLETED, null));

        verify(dispatcher).relay(ROOT);
        assertEquals("PENDING", rows.findBySession(ROOT).getFirst().getStatus().name(),
                "正常结束不该动队列状态");
    }

    @Test
    void failedTurnPausesTheQueueInsteadOfSendingTheNextMessage() {
        enqueue("第一条");
        enqueue("第二条");

        listener.onTurnEnded(context(ROOT, ExecutionState.FAILED, null));

        verifyNoInteractions(dispatcher);
        assertEquals("PAUSED", pendingTasks.snapshot(ROOT).entries().getFirst().status());
        assertEquals(PendingTaskService.PAUSED_BY_FAILED_TURN, pendingTasks.snapshot(ROOT).failure());
        assertTrue(pendingTasks.claim(ROOT).isEmpty(), "失败后整队等用户决定，第二条不能自己发出去");
    }

    /** run 抛异常时执行状态可能还没落成 FAILED：只要带着失败文本，同样按失败处理。 */
    @Test
    void throwableWithoutTerminalStateStillCountsAsFailure() {
        enqueue("排队的一条");

        listener.onTurnEnded(context(ROOT, null, "检查点保存失败"));

        verifyNoInteractions(dispatcher);
        assertEquals("PAUSED", pendingTasks.snapshot(ROOT).entries().getFirst().status());
    }

    @Test
    void cancelledTurnHandsTheDecisionToTheDispatcher() {
        enqueue("排队的一条");

        listener.onTurnEnded(context(ROOT, ExecutionState.CANCELLED, null));

        verify(dispatcher).relay(ROOT);
        assertEquals("PENDING", rows.findBySession(ROOT).getFirst().getStatus().name(),
                "被取消的一轮不改队头状态：「立即发送」要靠它可派发才能接着发");
    }

    /** 用户手停：停止入口已把队头暂停，于是接力「有队头可认领」这件事自然不成立。 */
    @Test
    void stoppedTurnHasNothingToRelayBecauseTheHeadIsPaused() {
        enqueue("第一条");
        enqueue("第二条");
        pendingTasks.pauseForStop(ROOT);

        listener.onTurnEnded(context(ROOT, ExecutionState.CANCELLED, null));

        assertTrue(pendingTasks.claim(ROOT).isEmpty(), "手停后整队停摆，第二条不能自己发出去");
        assertEquals("PAUSED", pendingTasks.snapshot(ROOT).entries().getFirst().status());
    }

    /** 子执行结束不是「根的这一轮结束」：不能拿子会话的身份去动根的队列。 */
    @Test
    void childTurnDoesNotTouchTheRootQueue() {
        enqueue("排队的一条");

        listener.onTurnEnded(context(CHILD, ExecutionState.FAILED, null));

        verifyNoInteractions(dispatcher);
        assertEquals("PENDING", rows.findBySession(ROOT).getFirst().getStatus().name());
    }
}
