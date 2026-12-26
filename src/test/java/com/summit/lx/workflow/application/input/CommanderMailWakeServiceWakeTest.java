package com.summit.lx.workflow.application.input;

import com.summit.core.agent.AgentRequest;
import com.summit.core.agent.AgentRuntimeParameters;
import com.summit.core.agent.Execution;
import com.summit.core.runtime.loop.ExecutionRepository;
import com.summit.lx.execution.ExecutionAttributes;
import com.summit.lx.execution.ExecutionStatusCodes;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.team.application.service.TeamService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 投递后唤醒判定的成员侧：主理人回信只唤醒「收件子会话里仍为 SUSPENDED 的执行」。
 *
 * <p>唤醒目标写成「Agent 粒度」或「会话粒度」都会打偏：唤了主理人、唤了终态执行、
 * 唤了仍在跑的执行，结果分别是「回到主理人自转」和「重复拉起」。判据只能落在
 * 未终结执行里仍挂起的那一个。</p>
 */
class CommanderMailWakeServiceWakeTest {

    private static final long ROOT_SESSION_ID = 405L;
    private static final long SUB_SESSION_ID = 7002L;
    private static final long SUSPENDED_EXECUTION_ID = 1234L;
    private static final long RUNNING_EXECUTION_ID = 1235L;
    private static final long COMPLETED_EXECUTION_ID = 1236L;

    private final InputWakeupService wakeups = mock(InputWakeupService.class);
    private final ExecutionRepository rootExecutions = mock(ExecutionRepository.class);
    private final com.summit.lx.execution.domain.repository.ExecutionRepository unfinished =
            mock(com.summit.lx.execution.domain.repository.ExecutionRepository.class);
    private final CommanderMailWakeService service = new CommanderMailWakeService(
            new StaticListableBeanFactory(Map.of("executions", rootExecutions))
                    .getBeanProvider(ExecutionRepository.class),
            wakeups, unfinished, mock(SessionRepository.class), mock(TeamService.class));

    @Test
    @DisplayName("回信到达：只唤醒收件子会话里挂起的那一个执行")
    void replyToMemberWakesItsSuspendedExecutionOnly() {
        when(unfinished.findUnfinishedBySessions(List.of(SUB_SESSION_ID))).thenReturn(List.of(
                executionRow(SUSPENDED_EXECUTION_ID, ExecutionStatusCodes.SUSPENDED),
                executionRow(RUNNING_EXECUTION_ID, ExecutionStatusCodes.RUNNING),
                executionRow(COMPLETED_EXECUTION_ID, ExecutionStatusCodes.COMPLETED)));

        service.wakeWaiter(SUB_SESSION_ID);

        verify(wakeups).resumeIfInputPending(SUSPENDED_EXECUTION_ID);
        verifyNoMoreInteractions(wakeups);
        verifyNoInteractions(rootExecutions);
    }

    @Test
    @DisplayName("收件会话为空：不唤醒任何人")
    void nullWaiterSessionWakesNobody() {
        service.wakeWaiter(null);

        verifyNoInteractions(wakeups, unfinished);
    }

    @Test
    @DisplayName("唤醒失败只记日志：邮件已经投出去了，不得反报成发信失败")
    void wakeFailureIsLoggedNotThrown() {
        when(unfinished.findUnfinishedBySessions(List.of(SUB_SESSION_ID)))
                .thenThrow(new IllegalStateException("未终结执行查询失败"));

        assertDoesNotThrow(() -> service.wakeWaiter(SUB_SESSION_ID));
        verifyNoInteractions(wakeups);
    }

    @Test
    @DisplayName("主理人身份只读解析：角色与所在会话各自取自根执行快照，查不到时给 null，不抛异常")
    void commanderIdentityIsNullOrResolvedFromRootExecutionSnapshot() {
        when(rootExecutions.findById("900")).thenReturn(Optional.of(Execution.builder().id("900")
                .agentRequest(AgentRequest.builder().runtimeParameters(AgentRuntimeParameters.builder()
                        .attributes(Map.of(ExecutionAttributes.AGENT_ID, "100",
                                ExecutionAttributes.SESSION_ID, String.valueOf(ROOT_SESSION_ID))).build()).build()).build()));

        assertEquals(100L, service.commanderRoleId(900L));
        assertEquals(ROOT_SESSION_ID, service.rootSessionId(900L));
        assertNull(service.commanderRoleId(901L), "查不到根执行时返回 null，由调用方决定退化口径");
        assertNull(service.rootSessionId(901L));
    }

    private static com.summit.lx.execution.domain.model.Execution executionRow(long id, int status) {
        com.summit.lx.execution.domain.model.Execution row = new com.summit.lx.execution.domain.model.Execution();
        row.setId(id);
        row.setStatus(status);
        return row;
    }
}
