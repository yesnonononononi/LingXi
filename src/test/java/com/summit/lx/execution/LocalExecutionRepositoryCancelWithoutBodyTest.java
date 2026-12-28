package com.summit.lx.execution;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.lx.execution.application.port.ExecutionCheckpointStore;
import com.summit.lx.execution.application.service.ExecutionCheckpointService;
import com.summit.lx.workflow.infrastructure.harness.LocalExecutionRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 无检查点正文的执行（外部 ACP）也能被取消。
 *
 * <p>取消的存在性判据是状态列，不是正文文件：外部执行从不写检查点正文，若沿用「读不到正文就当
 * 执行不存在」，每次停止都会在取消链路上抛错并被吞成告警，执行行永远落不到取消状态。</p>
 */
class LocalExecutionRepositoryCancelWithoutBodyTest {

    private static final long EXECUTION_ID = 7001L;
    private static final long SESSION_ID = 900L;

    @Test
    void cancelWritesStatusColumnWhenTheExecutionHasNoCheckpointBody() {
        ExecutionCheckpointService checkpoints = mock(ExecutionCheckpointService.class);
        when(checkpoints.find(EXECUTION_ID)).thenReturn(Optional.of(
                new ExecutionCheckpointService.StoredCheckpoint(null, ExecutionStatusCodes.RUNNING, null, SESSION_ID)));
        LocalExecutionRepository repository = repository(checkpoints);

        repository.requireCancel(String.valueOf(EXECUTION_ID));

        ArgumentCaptor<ExecutionCheckpointService.CheckpointWrite> write =
                ArgumentCaptor.forClass(ExecutionCheckpointService.CheckpointWrite.class);
        verify(checkpoints).save(write.capture());
        assertEquals(ExecutionStatusCodes.CANCELLED, write.getValue().status());
        assertEquals(EXECUTION_ID, write.getValue().executionId());
        assertEquals(SESSION_ID, write.getValue().sessionId());
    }

    private static LocalExecutionRepository repository(ExecutionCheckpointService checkpoints) {
        ObjectProvider<PlatformTransactionManager> transactions = provider();
        when(transactions.getIfAvailable()).thenReturn(null);
        return new LocalExecutionRepository(checkpoints, new ObjectMapper(),
                mock(ExecutionCheckpointStore.class), provider(), provider(), transactions);
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider() {
        return mock(ObjectProvider.class);
    }
}
