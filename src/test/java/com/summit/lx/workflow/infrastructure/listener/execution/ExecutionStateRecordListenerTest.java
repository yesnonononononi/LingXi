package com.summit.lx.workflow.infrastructure.listener.execution;

import com.summit.lx.execution.ExecutionStatusCodes;
import com.summit.lx.execution.application.service.ExecutionCheckpointService;
import com.summit.lx.execution.application.service.ExecutionLocator;
import com.summit.lx.execution.application.service.SessionExecutionStateChanged;
import com.summit.lx.execution.domain.model.Execution;
import com.summit.lx.execution.domain.repository.ExecutionRepository;
import com.summit.lx.workflow.infrastructure.lifecycle.SessionExecutionRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 外部 ACP 根执行停止之后，同一会话必须能立刻受理下一轮。
 *
 * <p>外部执行不持有框架运行占用，登记只能由「状态真的落库」驱动。这条用例把状态写入与登记
 * 串成一条链（发布者直接投给监听器，等价于提交后回调）：漏了终态登记，{@code finishRoot} 会留下
 * 一个永不收口的槽位，下一轮在 {@code beginRoot} 上被永久判为「该会话正在执行中」。</p>
 */
class ExecutionStateRecordListenerTest {

    private static final long ROOT_SESSION_ID = 900L;
    private static final long EXECUTION_ID = 7001L;

    @Test
    void stoppedExternalExecutionReleasesTheRootForTheNextRound() {
        ExecutionRepository rows = mock(ExecutionRepository.class);
        Execution row = Execution.createCheckpoint(EXECUTION_ID, ROOT_SESSION_ID,
                ExecutionStatusCodes.CREATED, null, LocalDateTime.now(), null, null);
        when(rows.findCheckpointSummary(EXECUTION_ID)).thenReturn(Optional.of(row));

        SessionExecutionRegistry registry = new SessionExecutionRegistry();
        ExecutionStateRecordListener listener =
                new ExecutionStateRecordListener(registry, mock(ExecutionLocator.class));
        ApplicationEventPublisher publisher = event -> {
            if (event instanceof SessionExecutionStateChanged changed) {
                listener.onExecutionStateChanged(changed);
            }
        };
        ExecutionCheckpointService checkpoints = new ExecutionCheckpointService(rows, publisher);

        registry.beginRoot(ROOT_SESSION_ID, String.valueOf(EXECUTION_ID));
        checkpoints.save(ExecutionCheckpointService.CheckpointWrite.withoutBody(EXECUTION_ID, ROOT_SESSION_ID,
                ExecutionStatusCodes.RUNNING, null, Instant.now(), null));
        // 停止：库内未终结行被重新登记占用（committed 置位），随后取消落库。
        registry.restoreExecution(ROOT_SESSION_ID, ROOT_SESSION_ID, String.valueOf(EXECUTION_ID));
        checkpoints.save(ExecutionCheckpointService.CheckpointWrite.withoutBody(EXECUTION_ID, ROOT_SESSION_ID,
                ExecutionStatusCodes.CANCELLED, null, null, Instant.now()));
        registry.finishRoot(ROOT_SESSION_ID, String.valueOf(EXECUTION_ID));

        assertDoesNotThrow(() -> registry.beginRoot(ROOT_SESSION_ID, "7002"),
                "停止收尾之后必须能重新受理：终态没登记会让槽位永远留在根视图里");
    }
}
