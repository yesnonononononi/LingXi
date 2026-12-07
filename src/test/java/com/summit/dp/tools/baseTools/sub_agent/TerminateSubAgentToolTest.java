package com.summit.dp.tools.baseTools.sub_agent;

import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.dp.execution.ExecutionAttributes;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.repo.SessionRepository;
import com.summit.dp.workflow.application.chat.SessionExecutionStopper;
import com.summit.dp.workflow.infrastructure.tools.sub_agent.SubAgentToolScope;
import com.summit.dp.workflow.infrastructure.tools.sub_agent.TerminateSubAgentTool;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

/** 终止子代理：只负责把「终止哪个队员」翻译成一个子会话，取消本身交给共用链路。 */
class TerminateSubAgentToolTest {
    private static final long ROOT_SESSION_ID = 500L;
    private static final long CHILD_SESSION_ID = 7001L;
    private static final long COMMANDER_AGENT_ID = 100L;
    private static final long TARGET_AGENT_ID = 7L;

    private final SessionRepository sessionRepository = mock(SessionRepository.class);
    private final SessionExecutionStopper executionStopper = mock(SessionExecutionStopper.class);
    private final TerminateSubAgentTool tool = new TerminateSubAgentTool(sessionRepository, executionStopper,
            new SubAgentToolScope(sessionRepository));

    @Test
    void terminationGoesThroughTheSharedCancelChainScopedToTheSubSession() {
        givenSubSession();
        when(executionStopper.stopChild(ROOT_SESSION_ID, CHILD_SESSION_ID)).thenReturn(2);

        ToolExecuteResult result = tool.execute(commander(String.valueOf(TARGET_AGENT_ID)));

        assertTrue(result.isSuccess(), result.getToolOutput());
        // 取消链路只此一条：工具不得自己发取消，也不得自己找执行标识。
        verify(executionStopper, times(1)).stopChild(ROOT_SESSION_ID, CHILD_SESSION_ID);
        verifyNoMoreInteractions(executionStopper);
        assertTrue(result.getToolOutput().contains("2"), result.getToolOutput());
    }

    @Test
    void nothingRunningIsReportedInsteadOfPretendingToCancel() {
        givenSubSession();
        when(executionStopper.stopChild(ROOT_SESSION_ID, CHILD_SESSION_ID)).thenReturn(0);

        ToolExecuteResult result = tool.execute(commander(String.valueOf(TARGET_AGENT_ID)));

        assertTrue(result.isSuccess(), result.getToolOutput());
        assertTrue(result.getToolOutput().contains("没有在执行"), result.getToolOutput());
    }

    @Test
    void unknownTeammateNeverReachesTheCancelChain() {
        when(sessionRepository.findByRootAndAgent(ROOT_SESSION_ID, TARGET_AGENT_ID)).thenReturn(Optional.empty());

        ToolExecuteResult result = tool.execute(commander(String.valueOf(TARGET_AGENT_ID)));

        assertFalse(result.isSuccess());
        verifyNoInteractions(executionStopper);
    }

    @Test
    void subExecutionCannotTerminateOtherExecutions() {
        ToolExecuteResult result = tool.execute(ToolExecution.builder().executionId("1234")
                .attributes(memberAttributes()).args(args(TARGET_AGENT_ID)).build());

        assertFalse(result.isSuccess());
        verifyNoInteractions(sessionRepository, executionStopper);
    }

    @Test
    void commanderCannotTerminateItself() {
        ToolExecuteResult result = tool.execute(commander(String.valueOf(COMMANDER_AGENT_ID)));

        assertFalse(result.isSuccess());
        verifyNoInteractions(executionStopper);
    }

    @Test
    void missingAgentIdIsRejectedWithoutTouchingTheCancelChain() {
        ToolExecuteResult result = tool.execute(commander(""));

        assertFalse(result.isSuccess());
        verifyNoInteractions(sessionRepository, executionStopper);
        verify(executionStopper, never()).stopChild(anyLong(), anyLong());
    }

    private void givenSubSession() {
        Session subSession = mock(Session.class);
        when(subSession.getId()).thenReturn(CHILD_SESSION_ID);
        when(sessionRepository.findByRootAndAgent(ROOT_SESSION_ID, TARGET_AGENT_ID)).thenReturn(Optional.of(subSession));
    }

    private static ToolExecution commander(String agentId) {
        return ToolExecution.builder().executionId("900").attributes(commanderAttributes()).args(args(agentId)).build();
    }

    private static String args(long agentId) {
        return args(String.valueOf(agentId));
    }

    /** 空串表示模型没给 agentId：工具必须自己拒绝，不能拿空参去查库。 */
    private static String args(String agentId) {
        return agentId.isEmpty() ? "{}" : "{\"agentId\":" + agentId + "}";
    }

    private static Map<String, Object> commanderAttributes() {
        return Map.of(ExecutionAttributes.AGENT_ID, String.valueOf(COMMANDER_AGENT_ID),
                ExecutionAttributes.SESSION_ID, String.valueOf(ROOT_SESSION_ID));
    }

    /** 子执行带 {@code ROOT_SESSION_ID}：它本身是被委派方，没有终止权。 */
    private static Map<String, Object> memberAttributes() {
        return Map.of(ExecutionAttributes.AGENT_ID, String.valueOf(TARGET_AGENT_ID),
                ExecutionAttributes.SESSION_ID, String.valueOf(CHILD_SESSION_ID),
                ExecutionAttributes.ROOT_SESSION_ID, String.valueOf(ROOT_SESSION_ID));
    }
}
