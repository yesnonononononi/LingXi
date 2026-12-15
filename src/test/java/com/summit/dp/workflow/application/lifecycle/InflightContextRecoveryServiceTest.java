package com.summit.dp.workflow.application.lifecycle;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.conversation.api.ToolCallRequest;
import com.summit.core.conversation.message.AiMessageEntity;
import com.summit.core.conversation.message.Message;
import com.summit.core.conversation.message.ToolMessageEntity;
import com.summit.core.conversation.message.UserMessageEntity;
import com.summit.dp.execution.ExecutionRepositoryTestFactory;
import com.summit.dp.execution.domain.model.Execution;
import com.summit.dp.execution.domain.repository.ExecutionRepository;
import com.summit.dp.execution.domain.repository.ExecutionResumeTaskRepository;
import com.summit.dp.session.application.service.ModelContextService;
import com.summit.dp.session.domain.model.SessionContext;
import com.summit.dp.session.domain.repo.SessionContextRepository;
import com.summit.dp.session.infrastructure.context.LocalSessionContextFileStore;
import com.summit.dp.session.infrastructure.context.LocalSessionContextInflightStore;
import com.summit.dp.shared.concurrent.ManagedAsyncExecutor;
import com.summit.dp.workflow.infrastructure.config.JsonConfig;
import com.summit.dp.workflow.infrastructure.lifecycle.ContextRecoveringFailureObserver;
import com.summit.dp.workflow.infrastructure.lifecycle.startup.ExecutionStartupReaper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.InOrder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** 崩溃运行上下文合入与 {@link ExecutionStartupReaper} 采集/收口顺序验证。 */
class InflightContextRecoveryServiceTest {

    private final ObjectMapper mapper = new JsonConfig().objectMapper();

    @TempDir
    Path dataDir;

    private LocalSessionContextInflightStore inflightStore() {
        return new LocalSessionContextInflightStore(dataDir.toString(), mapper);
    }

    private ModelContextService modelContextService(SessionContextRepository contextRepository,
                                                    LocalSessionContextInflightStore inflightStore) {
        ObjectProvider<com.summit.dp.session.application.port.SessionContextInflightStore> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(inflightStore);
        return new ModelContextService(contextRepository,
                new LocalSessionContextFileStore(dataDir.toString(), mapper),
                ExecutionRepositoryTestFactory.noTransactions(),
                provider);
    }

    @Test
    void recoversLatestOrphanPerSessionTrimsUnpairedToolCallsAndCleansWal() {
        LocalSessionContextInflightStore inflight = inflightStore();
        SessionContextRepository contextRepository = mock(SessionContextRepository.class);
        when(contextRepository.findSummary(101L)).thenReturn(Optional.empty());
        ModelContextService modelContextService = modelContextService(contextRepository, inflight);
        InflightContextRecoveryService recovery = new InflightContextRecoveryService(inflight, modelContextService);

        // 同会话存在两条孤儿时只合入 id 较大的那一条，且尾部的悬空 tool_call 必须被修剪。
        inflight.rewrite(101L, "4001", List.of(UserMessageEntity.from("stale")));
        inflight.rewrite(101L, "4002", List.of(
                UserMessageEntity.from("q1"),
                AiMessageEntity.builder().text("completed-step")
                        .toolCalls(List.of(new ToolCallRequest("c1", "read", 0, "{}")))
                        .build(),
                ToolMessageEntity.builder().id("c1").name("read").toolOutput("ok").build(),
                AiMessageEntity.builder().text("dangling-step")
                        .toolCalls(List.of(new ToolCallRequest("c2", "write", 0, "{}")))
                        .build()));

        Execution older = orphan(4001L, 101L);
        Execution newer = orphan(4002L, 101L);
        Execution missingWal = orphan(4003L, 102L);

        int count = recovery.recover(List.of(older, newer, missingWal));

        assertEquals(1, count);
        var savedCaptor = org.mockito.ArgumentCaptor.forClass(SessionContext.class);
        verify(contextRepository).save(savedCaptor.capture());
        String bodyId = savedCaptor.getValue().getSnapshotFile();
        when(contextRepository.findSummary(101L))
                .thenReturn(Optional.of(SessionContext.restoreSummary(101L, 1L, bodyId)));

        List<Message> restored = modelContextService.find(101L).orElseThrow();
        assertEquals(4, restored.size());
        assertEquals("q1", restored.get(0).text());
        assertEquals("ok", restored.get(2).text());
        UserMessageEntity notice = assertInstanceOf(UserMessageEntity.class, restored.get(3));
        assertEquals(ContextRecoveringFailureObserver.INTERRUPTION_NOTE, notice.text());
        assertTrue(notice.hasCompactionMarker());
        assertFalse(notice.authoredByUser());

        // 权威提交后，该会话下全部 inflight WAL 文件已被清理。
        assertFalse(Files.exists(dataDir.resolve("session-context/101/inflight-4001.jsonl")));
        assertFalse(Files.exists(dataDir.resolve("session-context/101/inflight-4002.jsonl")));
    }

    @Test
    void startupReaperCollectsOrphansBeforeMarkingFailedAndRecoversAfterward() {
        ExecutionRepository executionRepository = mock(ExecutionRepository.class);
        ExecutionResumeTaskRepository resumeTaskRepository = mock(ExecutionResumeTaskRepository.class);
        ResumeDispatchPort resumeDispatch = mock(ResumeDispatchPort.class);
        com.summit.core.runtime.loop.ExecutionRepository checkpointRepository =
                mock(com.summit.core.runtime.loop.ExecutionRepository.class);
        ExecutionLifecycleProjection projection = mock(ExecutionLifecycleProjection.class);
        ManagedAsyncExecutor asyncExecutor = mock(ManagedAsyncExecutor.class);
        InflightContextRecoveryService recovery = mock(InflightContextRecoveryService.class);

        List<Execution> orphans = List.of(orphan(5001L, 201L));
        when(resumeTaskRepository.listUnfinished(anyInt())).thenReturn(List.of());
        when(executionRepository.findOrphanRuns()).thenReturn(orphans);
        when(executionRepository.markOrphanRunsFailed()).thenReturn(1);
        when(asyncExecutor.tryExecute(anyString(), any())).thenReturn(true);

        ExecutionStartupReaper reaper = new ExecutionStartupReaper(
                executionRepository, resumeTaskRepository, resumeDispatch,
                checkpointRepository, projection, asyncExecutor, recovery);

        reaper.onApplicationEvent(mock(ApplicationReadyEvent.class));

        InOrder order = inOrder(executionRepository, recovery);
        order.verify(executionRepository).findOrphanRuns();
        order.verify(executionRepository).markOrphanRunsFailed();
        order.verify(recovery).recover(orphans);
    }

    private static Execution orphan(long id, long sessionId) {
        Execution execution = new Execution();
        execution.setId(id);
        execution.setSessionId(sessionId);
        return execution;
    }
}
