package com.summit.dp.workflow.infrastructure.lifecycle;

import com.summit.dp.execution.ExecutionStatusCodes;
import com.summit.dp.execution.domain.model.Execution;
import com.summit.dp.execution.domain.repository.ExecutionRepository;
import com.summit.dp.shared.exception.ClientException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 会话执行闸门的两道判据：删除只拦「真的还有线程在写」的状态，换绑连挂起一起拦。
 *
 * <p>两道判据拦错方向的代价都很实在：删除拦太松，运行线程会在会话行消失后写出永久孤儿；
 * 删除拦太死，一条挂起执行就让用户再也删不掉这个会话。换绑则相反 —— 放过挂起，恢复出来的
 * 主理人顶着旧队人设、委派却按新队解析，连之前的队员都不认识。</p>
 */
class RunningExecutionGuardTest {

    private final ExecutionRepository executions = mock(ExecutionRepository.class);
    private final RunningExecutionGuard guard = new RunningExecutionGuard(executions);

    @Test
    void rejectsWhenAnExecutionIsStillRunning() {
        when(executions.findUnfinishedBySessions(List.of(1L))).thenReturn(List.of(execution(9L, ExecutionStatusCodes.RUNNING)));

        assertThrows(ClientException.class, () -> guard.requireNoRunningExecution(List.of(1L)));
    }

    @Test
    void rejectsWhenAnExecutionWasAcceptedButNotStarted() {
        when(executions.findUnfinishedBySessions(List.of(1L))).thenReturn(List.of(execution(9L, ExecutionStatusCodes.CREATED)));

        assertThrows(ClientException.class, () -> guard.requireNoRunningExecution(List.of(1L)));
    }

    @Test
    @DisplayName("删除会话：挂起没有线程在写，删掉正等于放弃挂起，不拦")
    void allowsDeletionWhenTheOnlyExecutionIsSuspended() {
        when(executions.findUnfinishedBySessions(List.of(1L))).thenReturn(List.of(execution(9L, ExecutionStatusCodes.SUSPENDED)));

        assertDoesNotThrow(() -> guard.requireNoRunningExecution(List.of(1L)));
    }

    @Test
    @DisplayName("换绑团队：挂起也算这一轮没走完，拒绝（恢复不重建提示词）")
    void rejectsTeamRebindWhileTheOnlyExecutionIsSuspended() {
        when(executions.findUnfinishedBySessions(List.of(1L))).thenReturn(List.of(execution(9L, ExecutionStatusCodes.SUSPENDED)));

        assertThrows(ClientException.class, () -> guard.requireNoUnfinishedExecution(List.of(1L), "拒绝"));
    }

    @Test
    @DisplayName("换绑团队：终态执行不算「这一轮」，放行")
    void allowsTeamRebindOnceEveryExecutionIsTerminal() {
        when(executions.findUnfinishedBySessions(List.of(1L))).thenReturn(List.of(execution(9L, ExecutionStatusCodes.COMPLETED)));

        assertDoesNotThrow(() -> guard.requireNoUnfinishedExecution(List.of(1L), "拒绝"));
    }

    @Test
    void allowsDeletionWhenNothingIsUnfinished() {
        when(executions.findUnfinishedBySessions(List.of(1L))).thenReturn(List.of());

        assertDoesNotThrow(() -> guard.requireNoRunningExecution(List.of(1L)));
    }

    private static Execution execution(long id, int status) {
        return Execution.restoreCheckpointSummary(id, 1L, status, 0L, 1L, null);
    }
}
