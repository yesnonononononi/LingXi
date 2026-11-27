package com.summit.dp.session;

import com.summit.dp.checklist.domain.repository.ChecklistRepository;
import com.summit.dp.execution.application.service.ExecutionSessionCleanupService;
import com.summit.dp.session.application.port.SessionBulkClearPort;
import com.summit.dp.session.application.port.SessionExecutionGuard;
import com.summit.dp.session.application.port.SessionDraftImageStore;
import com.summit.dp.session.application.port.SessionDraftStore;
import com.summit.dp.session.application.port.SessionImageCache;
import com.summit.dp.session.application.service.ModelContextService;
import com.summit.dp.session.application.service.SessionAggregateService;
import com.summit.dp.session.application.service.SessionDataPurger;
import com.summit.dp.session.application.service.SessionNodeDeletion;
import com.summit.dp.session.application.service.SessionTreeDeleted;
import com.summit.dp.session.domain.repo.MessageRepository;
import com.summit.dp.session.domain.repo.SessionRepository;
import com.summit.dp.session.domain.repo.SessionTokenAuditRepository;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.task.domain.repository.TaskRepository;
import com.summit.dp.toolcall.domain.repo.ToolCallRepository;
import com.summit.dp.turn.domain.repo.ChatTurnRepository;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

/**
 * 删会话必须把「属于这个会话的一切」都带走。
 *
 * <p>这类缺陷的表现不在报错，而在磁盘与表缓慢膨胀：漏掉一行删语句，那批数据就再没人回收。
 * 因此每个存储都必须被显式点名验证 —— 少一个就是红。</p>
 */
class SessionDeleteCascadeTest {

    private static final List<Long> TREE = List.of(11L, 12L);

    private final MessageRepository messages = mock(MessageRepository.class);
    private final ChatTurnRepository turns = mock(ChatTurnRepository.class);
    private final TaskRepository tasks = mock(TaskRepository.class);
    private final ChecklistRepository checklists = mock(ChecklistRepository.class);
    private final SessionTokenAuditRepository tokenAudits = mock(SessionTokenAuditRepository.class);
    private final ToolCallRepository toolCalls = mock(ToolCallRepository.class);
    private final ExecutionSessionCleanupService executions = mock(ExecutionSessionCleanupService.class);
    private final ModelContextService contexts = mock(ModelContextService.class);
    private final SessionImageCache images = mock(SessionImageCache.class);
    private final SessionDraftStore drafts = mock(SessionDraftStore.class);
    private final SessionDraftImageStore draftImages = mock(SessionDraftImageStore.class);

    private final SessionDataPurger purger = new SessionDataPurger(messages, turns, tasks, checklists, tokenAudits,
            toolCalls, executions, contexts, images, drafts, draftImages);

    @Test
    void purgesEveryStoreOwnedByTheSessionTree() {
        List<Long> turnIds = List.of(101L, 102L);
        when(turns.findIdsBySessionIds(TREE)).thenReturn(turnIds);

        purger.purge(TREE);

        InOrder turnOrder = inOrder(turns, executions);
        turnOrder.verify(turns).findIdsBySessionIds(TREE);
        turnOrder.verify(turns).deleteBySessionIds(TREE);
        turnOrder.verify(executions).deleteBySessions(TREE, turnIds);

        verify(messages).batchDelBySessionIds(TREE);
        verify(tasks).deleteBySessionIds(TREE);
        verify(checklists).deleteBySessionIds(TREE);
        verify(tokenAudits).deleteBySessionIds(TREE);
        verify(toolCalls).deleteByConversationIds(TREE);
        verify(contexts).deleteBySessionIds(TREE);
        verify(images).deleteSessions(TREE);
        verify(drafts).delete(TREE);
    }

    @Test
    void emptySessionSetTouchesNothing() {
        purger.purge(List.of());

        verifyNoInteractions(messages, turns, tasks, checklists, tokenAudits, toolCalls, executions, contexts,
                images);
    }

    /** 顺序是契约：先解析树、再问执行、然后逐会话删行、再清附属数据。 */
    @Test
    void guardRunsBeforeAnyDeletion() {
        SessionRepository sessions = mock(SessionRepository.class);
        SessionExecutionGuard guard = mock(SessionExecutionGuard.class);
        SessionAggregateService aggregate = aggregate(sessions, guard);
        when(sessions.resolveTreeIds(7L)).thenReturn(TREE);

        aggregate.deleteById(7L);

        InOrder order = inOrder(sessions, guard, messages);
        order.verify(sessions).resolveTreeIds(7L);
        order.verify(guard).requireNoRunningExecution(TREE);
        order.verify(sessions).deleteByIds(List.of(12L));
        order.verify(messages).batchDelBySessionIds(List.of(12L));
    }

    /**
     * 一个会话一个短事务：整棵树不再打包成一个大事务。
     *
     * <p>子会话（后建、id 更大）先删，根会话最后删 —— 根行一消失，列表里就看不到这棵树，
     * 剩下的子会话也不会在删除中途被人打开。</p>
     */
    @Test
    void deletesEachSessionInItsOwnNodeLeafFirst() {
        SessionRepository sessions = mock(SessionRepository.class);
        SessionExecutionGuard guard = mock(SessionExecutionGuard.class);
        SessionAggregateService aggregate = aggregate(sessions, guard);
        when(sessions.resolveTreeIds(7L)).thenReturn(TREE);

        aggregate.deleteById(7L);

        InOrder order = inOrder(sessions, executions);
        order.verify(sessions).deleteByIds(List.of(12L));
        order.verify(executions).deleteBySessions(List.of(12L), List.of());
        order.verify(sessions).deleteByIds(List.of(11L));
        order.verify(executions).deleteBySessions(List.of(11L), List.of());
        verify(sessions, never()).deleteByIds(TREE);
    }

    /** 反向守护：入口方法自己不能带事务，否则又会退化成「整棵树一个大事务」。 */
    @Test
    void entryPointCarriesNoTransactionOfItsOwn() throws NoSuchMethodException {
        Method entry = SessionAggregateService.class.getMethod("deleteById", Long.class);

        assertNull(AnnotatedElementUtils.findMergedAnnotation(entry, Transactional.class),
                "deleteById 不能自带事务：事务边界必须落在单个会话上");
    }

    /** 反向守护：单会话删除必须是独立新事务，否则仍会被外层事务拉成一个长事务。 */
    @Test
    void singleNodeDeletionRunsInItsOwnTransaction() throws NoSuchMethodException {
        Transactional tx = SessionNodeDeletion.class.getMethod("deleteNode", Long.class)
                .getAnnotation(Transactional.class);

        assertNotNull(tx, "deleteNode 必须声明事务，且是 REQUIRES_NEW");
        assertEquals(Propagation.REQUIRES_NEW, tx.propagation());
    }

    /**
     * 幂等：目标已经不在时直接成功。
     *
     * <p>删除的目的已经达成，这里报失败只会产生副作用 —— 前端不知道该清哪一行，
     * 幽灵行就会一直留在侧栏，点一次弹一次错。</p>
     */
    @Test
    void deletingAnAlreadyGoneSessionSucceedsWithoutTouchingAnything() {
        SessionRepository sessions = mock(SessionRepository.class);
        SessionExecutionGuard guard = mock(SessionExecutionGuard.class);
        SessionAggregateService aggregate = aggregate(sessions, guard);
        when(sessions.resolveTreeIds(7L)).thenReturn(List.of());

        assertTrue(aggregate.deleteById(7L), "目标不存在必须视为删除成功");

        verify(sessions, never()).deleteByIds(anyList());
        verifyNoInteractions(guard, executions, images, contexts, messages);
    }

    @Test
    void rejectedDeletionLeavesEverythingInPlace() {
        SessionRepository sessions = mock(SessionRepository.class);
        SessionExecutionGuard guard = mock(SessionExecutionGuard.class);
        SessionAggregateService aggregate = aggregate(sessions, guard);
        when(sessions.resolveTreeIds(7L)).thenReturn(TREE);
        doThrow(new ClientException("会话仍在执行中，请先停止后再删除"))
                .when(guard).requireNoRunningExecution(TREE);

        assertThrows(ClientException.class, () -> aggregate.deleteById(7L));

        verify(sessions, never()).deleteByIds(anyList());
        verify(messages, never()).batchDelBySessionIds(anyList());
        verifyNoInteractions(images, executions, contexts);
    }

    @Test
    void deleteAllUsesBulkClearWithoutNPlusOneAndPreservesGuard() {
        SessionRepository sessions = mock(SessionRepository.class);
        SessionExecutionGuard guard = mock(SessionExecutionGuard.class);
        SessionBulkClearPort bulkClear = mock(SessionBulkClearPort.class);
        ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
        SessionAggregateService aggregate = new SessionAggregateService(
                sessions, messages, turns, guard, new SessionNodeDeletion(sessions, purger), events, bulkClear);
        when(sessions.findAllIds()).thenReturn(TREE);

        int count = aggregate.deleteAll();

        assertEquals(2, count);
        InOrder order = inOrder(guard, bulkClear, events);
        order.verify(guard).requireNoAnyRunningExecution();
        order.verify(bulkClear).clearAllSessionData();
        order.verify(events).publishEvent(new SessionTreeDeleted(TREE));
        verifyNoInteractions(executions, messages);
    }

    @Test
    void deleteAllWithNoSessionsStillClearsOrphanData() {
        SessionRepository sessions = mock(SessionRepository.class);
        SessionExecutionGuard guard = mock(SessionExecutionGuard.class);
        SessionBulkClearPort bulkClear = mock(SessionBulkClearPort.class);
        ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
        SessionAggregateService aggregate = new SessionAggregateService(
                sessions, messages, turns, guard, new SessionNodeDeletion(sessions, purger), events, bulkClear);
        when(sessions.findAllIds()).thenReturn(List.of());

        assertEquals(0, aggregate.deleteAll());
        verify(guard).requireNoAnyRunningExecution();
        verify(bulkClear).clearAllSessionData();
        verifyNoInteractions(events, executions, messages);
    }

    @Test
    void deleteAllRejectedWhenAnyExecutionIsRunning() {
        SessionRepository sessions = mock(SessionRepository.class);
        SessionExecutionGuard guard = mock(SessionExecutionGuard.class);
        SessionBulkClearPort bulkClear = mock(SessionBulkClearPort.class);
        SessionAggregateService aggregate = new SessionAggregateService(
                sessions, messages, turns, guard, new SessionNodeDeletion(sessions, purger),
                mock(ApplicationEventPublisher.class), bulkClear);
        doThrow(new ClientException("会话仍在执行中，请先停止后再删除"))
                .when(guard).requireNoAnyRunningExecution();

        assertThrows(ClientException.class, aggregate::deleteAll);
        verifyNoInteractions(bulkClear, executions, messages);
    }

    private SessionAggregateService aggregate(SessionRepository sessions, SessionExecutionGuard guard) {
        return new SessionAggregateService(sessions, messages, turns, guard,
                new SessionNodeDeletion(sessions, purger), mock(ApplicationEventPublisher.class));
    }
}
