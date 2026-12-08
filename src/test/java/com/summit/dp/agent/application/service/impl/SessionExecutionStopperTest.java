package com.summit.dp.agent.application.service.impl;

import com.summit.core.runtime.loop.ExecutionControl;
import com.summit.core.runtime.loop.ExecutionControlSignal;
import com.summit.dp.execution.ExecutionStatusCodes;
import com.summit.dp.execution.domain.model.Execution;
import com.summit.dp.execution.domain.repository.ExecutionRepository;
import com.summit.dp.session.application.port.SessionAttachmentStore;
import com.summit.dp.session.application.port.SessionDraftImageStore;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.repo.SessionRepository;
import com.summit.dp.turn.domain.model.SubmitMode;
import com.summit.dp.workflow.application.chat.ChatCommand;
import com.summit.dp.workflow.application.chat.ChatDocumentResolver;
import com.summit.dp.workflow.application.chat.ChatInputRules;
import com.summit.dp.workflow.application.chat.SessionExecutionStopper;
import com.summit.dp.workflow.infrastructure.document.DocumentExtractorRegistry;
import com.summit.dp.workflow.application.pending.PendingTaskOrdering;
import com.summit.dp.workflow.application.pending.PendingTaskService;
import com.summit.dp.workflow.infrastructure.lifecycle.ExecutionCoordination;
import com.summit.dp.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import com.summit.dp.workflow.pending.PendingTaskTestSupport;
import com.summit.dp.workflow.application.chat.ChatDocumentResolverFixtures;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 停止同时覆盖内存待启动任务和重启后只存在于数据库的挂起执行。 */
class SessionExecutionStopperTest {
    private final SessionRepository sessions = mock(SessionRepository.class);
    private final ExecutionRepository executions = mock(ExecutionRepository.class);
    private final ExecutionControl control = mock(ExecutionControl.class);
    private final SessionExecutionRegistry registry = new SessionExecutionRegistry();
    private final PendingTaskTestSupport.InMemoryRepository pendingRows = new PendingTaskTestSupport.InMemoryRepository();
    private final PendingTaskService pending = new PendingTaskService(pendingRows,
            new PendingTaskTestSupport.InMemoryAttachmentStore(), new ChatInputRules(200_000),
            mock(SessionDraftImageStore.class), new PendingTaskOrdering(pendingRows),
            new PendingTaskTestSupport.RecordingEvents(),
            ChatDocumentResolverFixtures.resolver(mock(SessionAttachmentStore.class),
                    new DocumentExtractorRegistry(List.of()), new ChatInputRules(200_000)),
            mock(SessionAttachmentStore.class));
    private final SessionExecutionStopper stopper = new SessionExecutionStopper(sessions, executions, registry, control, pending);

    @Test
    void stoppingOneChildLeavesSiblingsAndTheRootIntentUntouched() {
        registry.beginRoot(800L, "100");
        registry.registerPendingChild(800L, 555L, "101", "100");
        registry.registerPendingChild(800L, 556L, "102", "100");
        // 子会话里还有一条只存在于数据库的未结束执行：一次批量查询同样要把它补进取消范围
        when(executions.findUnfinishedBySessions(List.of(555L))).thenReturn(List.of(
                Execution.restoreCheckpointSummary(103L, 1L, ExecutionStatusCodes.SUSPENDED, 1L, 555L, null)));

        assertEquals(2, stopper.stopChild(800L, 555L));

        verify(control).cancel("101");
        verify(control).cancel("103");
        verify(control, never()).cancel("100");
        verify(control, never()).cancel("102");
        assertFalse(registry.isCancelled(800L), "终止一个子代理不代表用户要停掉根会话");
        assertFalse(registry.isExecutionCancelled("102"), "兄弟子执行的取消状态不能被连坐");
        assertTrue(registry.isRegistered("103"), "库里读到、内存无槽位的执行必须补登记，否则落库取消看不到它的归属");
    }

    @Test
    void oneBatchReadCompletesTheRegisteredTreeBeforeCancellingOutsideTheRootLock() {
        String pendingId = pending.enqueue(800L, new ChatCommand("待发送", 800L, null, null, null, null, SubmitMode.AUTO, List.of(), List.of()));
        registry.beginRoot(800L, "100");
        registry.registerPendingChild(800L, 555L, "101", "100");
        when(sessions.findSessionTree(800L)).thenReturn(List.of(
                Session.builder().id(800L).rootSessionId(0L).build(),
                Session.builder().id(556L).rootSessionId(800L).build()));
        when(executions.findUnfinishedBySessions(Set.of(800L, 556L))).thenReturn(List.of(
                Execution.restoreCheckpointSummary(102L, 1L, ExecutionStatusCodes.SUSPENDED, 1L, 556L, null)));
        doAnswer(call -> {
            assertFalse(Thread.holdsLock(ExecutionCoordination.monitor("control:800")));
            return null;
        }).when(control).cancel(anyString());

        stopper.stop(800L);

        verify(executions, times(1)).findUnfinishedBySessions(Set.of(800L, 556L));
        verify(control).cancel("100");
        verify(control).cancel("101");
        verify(control).cancel("102");
        assertFalse(registry.tryStartChild("101"));
        assertTrue(registry.acquire("102").isCancelRequired());
        assertTrue(pending.snapshot(800L).paused());
        assertEquals(pendingId, pending.snapshot(800L).entries().getFirst().id());
        assertTrue(pending.claim(800L).isEmpty());
    }

    @Test
    void lookupFailureStillCancelsRunningSignalsAndClosesNewRegistrations() {
        registry.beginRoot(800L, "100");
        ExecutionControlSignal signal = registry.acquire("100");
        when(sessions.findSessionTree(800L)).thenThrow(new IllegalStateException("模拟查询失败"));

        assertThrows(IllegalStateException.class, () -> stopper.stop(800L));

        assertTrue(signal.isCancelRequired());
        assertFalse(registry.registerPendingChild(800L, 555L, "101", "100"));
    }

    @Test
    void alreadyFinishedExecutionDoesNotPreventOtherChildrenFromBeingCancelled() {
        registry.registerPendingChild(800L, 555L, "101", null);
        registry.registerPendingChild(800L, 556L, "102", null);
        doThrow(new IllegalStateException("执行已经结束")).when(control).cancel("101");

        stopper.stop(800L);

        verify(control).cancel("102");
        assertTrue(registry.isExecutionCancelled("102"));
    }

    @Test
    void persistenceFailureDuringCancelStillCancelsOthersAndPropagatesFailure() {
        registry.registerPendingChild(800L, 555L, "101", null);
        registry.registerPendingChild(800L, 556L, "102", null);
        IllegalStateException persistenceError = new IllegalStateException(
                "保存执行检查点失败: executionId=101", new RuntimeException("db down"));
        doThrow(persistenceError).when(control).cancel("101");

        IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> stopper.stop(800L));

        assertSame(persistenceError, thrown);
        verify(control).cancel("102");
        assertTrue(registry.isExecutionCancelled("102"));
    }

    @Test
    void persistenceFailureWithoutCauseStillCountsAsPersistenceFailure() {
        registry.registerPendingChild(800L, 555L, "101", null);
        IllegalStateException persistenceError = new IllegalStateException("保存执行检查点失败: executionId=101");
        doThrow(persistenceError).when(control).cancel("101");

        IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> stopper.stop(800L));

        assertSame(persistenceError, thrown);
    }
}
